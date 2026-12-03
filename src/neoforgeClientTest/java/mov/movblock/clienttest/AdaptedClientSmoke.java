package mov.movblock.clienttest;

import dev.engine_room.create_flywheel.lib.util.LevelAttached;
import dev.engine_room.create_flywheel.lib.util.RendererReloadCache;
import dev.engine_room.create_flywheel.lib.util.ResourceReloadHolder;
import dev.engine_room.flywheel.api.backend.Backend;
import dev.engine_room.flywheel.api.backend.BackendManager;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

@Mod(value = "create_bridge_smoke", dist = Dist.CLIENT)
public final class AdaptedClientSmoke {
    private int stage;
    private int ticks;
    private CompletableFuture<Void> reload;
    private final ResourceReloadHolder<Object> holder = new ResourceReloadHolder<>(Object::new);
    private final RendererReloadCache<String, Object> cache =
            new RendererReloadCache<>(key -> new Object());
    private final LevelAttached<Object> attached = new LevelAttached<>(level -> new Object());
    private Object holderBefore;
    private Object cacheBefore;
    private Object attachedBefore;
    private ClientLevel previousLevel;

    public AdaptedClientSmoke() {
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        try {
            if (++ticks > 2400)
                throw new IllegalStateException("Smoke test timed out at stage " + stage);
            if (stage == 0 && client.gui.screen() instanceof TitleScreen) {
                NativeWindow.assertHidden(client.getWindow().handle());
                if (!ModList.get().isLoaded("crankshaft")
                        || ModList.get().isLoaded("flywheel")
                        || !ModList.get().isLoaded("create_flywheel"))
                    throw new IllegalStateException("Renderer replacement did not take ownership");
                System.out.println("ADAPTED_SMOKE_MENU_PASSED");
                stage = 1;
                ticks = 0;
                client.createWorldOpenFlows()
                        .createFreshLevel(
                                "bridge-smoke-" + System.currentTimeMillis(),
                                new LevelSettings(
                                        "Bridge smoke",
                                        GameType.CREATIVE,
                                        LevelSettings.DifficultySettings.DEFAULT,
                                        true,
                                        WorldDataConfiguration.DEFAULT),
                                new WorldOptions(0L, false, false),
                                WorldPresets::createTestWorldDimensions,
                                client.gui.screen());
            } else if (stage == 1
                    && client.level != null
                    && client.player != null
                    && client.getSingleplayerServer() != null) {
                stage = 2;
                ticks = 0;
                var server = client.getSingleplayerServer();
                server.execute(
                        () -> {
                            var level = server.overworld();
                            String[] blocks = {
                                "creative_motor",
                                "shaft",
                                "cogwheel",
                                "water_wheel",
                                "large_water_wheel"
                            };
                            for (int i = 0; i < blocks.length; i++)
                                level.setBlockAndUpdate(
                                        new BlockPos(i * 3, 4, 0),
                                        BuiltInRegistries.BLOCK
                                                .getValue(Identifier.parse("create:" + blocks[i]))
                                                .defaultBlockState());
                            String[] addons =
                                    Boolean.getBoolean("bridge.clientTest.baseOnly")
                                            ? new String[0]
                                            : new String[] {
                                                "createaddition:alternator",
                                                "createdieselgenerators:diesel_engine",
                                                "create_connected:parallel_gearbox"
                                            };
                            for (int i = 0; i < addons.length; i++)
                                level.setBlockAndUpdate(
                                        new BlockPos(i * 4 + 2, 4, -4),
                                        BuiltInRegistries.BLOCK
                                                .getValue(Identifier.parse(addons[i]))
                                                .defaultBlockState());
                            for (var player : server.getPlayerList().getPlayers())
                                player.connection.teleport(6, 7, 16, 180, 15);
                        });
            } else if (stage == 2 && ticks > 160) {
                requireVisuals(client, "before reload");
                holderBefore = holder.get();
                cacheBefore = cache.get("sample");
                previousLevel = client.level;
                attachedBefore = attached.get(previousLevel);
                stage = 3;
                ticks = 0;
                reload = client.reloadResourcePacks();
            } else if (stage == 3 && reload.isDone() && ticks > 160) {
                reload.join();
                requireVisuals(client, "after reload");
                if (holder.get() == holderBefore || cache.get("sample") == cacheBefore)
                    throw new IllegalStateException(
                            "Migrated library caches were not invalidated on reload");
                stage = 4;
                ticks = 0;
                client.disconnectWithSavingScreen();
            } else if (stage == 4 && client.level == null && ticks > 40) {
                if (attached.get(previousLevel) == attachedBefore)
                    throw new IllegalStateException("Migrated level cache survived world unload");
                Files.writeString(
                        Path.of("adapted-smoke-passed.txt"),
                        "Startup, native block visuals, reload, and shutdown requested\n");
                System.out.println("ADAPTED_CLIENT_SMOKE_PASSED");
                stage = 5;
                client.stop();
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            try {
                Files.writeString(Path.of("adapted-smoke-failed.txt"), failure.toString());
            } catch (Exception writing) {
                failure.addSuppressed(writing);
            }
            stage = 5;
            client.stop();
        }
    }

    private static void requireVisuals(Minecraft client, String phase) {
        if (!BackendManager.isBackendOn())
            throw new IllegalStateException("CrankShaft backend disabled " + phase);
        String backend = Backend.REGISTRY.getIdOrThrow(BackendManager.currentBackend()).toString();
        if (!backend.equals(System.getProperty("bridge.clientTest.backend")))
            throw new IllegalStateException("Unexpected backend " + backend + " " + phase);
        var manager = VisualizationManager.getOrThrow(client.level);
        int count = manager.blockEntities().visualCount();
        int expected = Boolean.getBoolean("bridge.clientTest.baseOnly") ? 5 : 8;
        if (count < expected)
            throw new IllegalStateException(
                    "Expected "
                            + expected
                            + " native Create/addon visuals "
                            + phase
                            + ", found "
                            + count);
        System.out.println(
                "ADAPTED_NATIVE_VISUALS " + phase + " count=" + count + " backend=" + backend);
    }
}
