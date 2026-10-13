package mov.movblock.clienttest;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.engine_room.flywheel.api.backend.Backend;
import dev.engine_room.flywheel.api.backend.BackendManager;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.api.visualization.VisualizerRegistry;
import dev.engine_room.flywheel.backend.BackendConfig;
import dev.engine_room.flywheel.impl.visualization.VisualManagerImpl;
import mov.movblock.clienttest.mixin.NativeVisualStorageAccess;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class BridgeClientTest implements FabricClientGameTest {
    private record AddonSample(String block, BlockPos position, String visual) {}

    private static final AddonSample[] ADDON_SAMPLES = {
        new AddonSample(
                "create_bb:l_0100",
                new BlockPos(-6, 4, 4),
                "com.zurrtum.create.client.content.trains.bogey.BogeyBlockEntityVisual"),
        new AddonSample(
                "create_connected:andesite_encased_cross_connector", new BlockPos(-4, 4, 4), null),
        new AddonSample(
                "createaddition:alternator",
                new BlockPos(-2, 4, 4),
                "com.mrh0.createaddition.blocks.alternator.AlternatorVisual"),
        new AddonSample(
                "bits_n_bobs:andesite_encased_flanged_cogwheel",
                new BlockPos(0, 4, 4),
                "com.kipti.bnb.content.kinetics.encased_blocks.cogwheel.BnbEncasedFlangedCogVisual"),
        new AddonSample(
                "createdieselgenerators:andesite_girder_encased_shaft",
                new BlockPos(2, 4, 4),
                "com.zurrtum.create.client.content.kinetics.base.ShaftVisual"),
        new AddonSample("powergrid:alarm_bell", new BlockPos(4, 4, 4), null),
        new AddonSample("railways:big_buffer", new BlockPos(6, 4, 4), null),
        new AddonSample(
                "create_connected:parallel_gearbox",
                new BlockPos(-10, 4, 7),
                "com.hlysine.create_connected.content.parallelgearbox.ParallelGearboxVisual"),
        new AddonSample(
                "powergrid:generator_clutch",
                new BlockPos(-8, 4, 7),
                "org.patryk3211.powergrid.kinetics.generator.clutch.GeneratorClutchVisual"),
        new AddonSample(
                "railways:wide_doubleaxle_bogey",
                new BlockPos(-6, 4, 7),
                "com.zurrtum.create.client.content.trains.bogey.BogeyBlockEntityVisual")
    };
    private static final BlockPos FOLDING_DOOR = new BlockPos(-10, 4, 0);
    private static final List<AddonSample> SAMPLES =
            Stream.concat(
                            Arrays.stream(ADDON_SAMPLES),
                            Stream.of(
                                            new AddonSample(
                                                    "copycats:copycat_cogwheel",
                                                    new BlockPos(-10, 4, 9),
                                                    "com.copycatsplus.copycats.content.copycat.cogwheel.CopycatCogWheelVisual"),
                                            new AddonSample(
                                                    "copycats:copycat_shaft",
                                                    new BlockPos(-7, 4, 9),
                                                    null),
                                            new AddonSample(
                                                    "create_dragons_plus:fluid_hatch",
                                                    new BlockPos(-4, 4, 9),
                                                    null),
                                            new AddonSample(
                                                    "create_enchantment_industry:blaze_enchanter",
                                                    new BlockPos(-1, 4, 9),
                                                    "plus.dragons.createdragonsplus.common.processing.blaze.BlazeBlockVisual"),
                                            new AddonSample(
                                                    "create_enchantment_industry:classic_blaze_enchanter",
                                                    new BlockPos(2, 4, 9),
                                                    "plus.dragons.createenchantmentindustry.common.processing.classic_enchanter.ClassicBlazeEnchanterVisual"),
                                            new AddonSample(
                                                    "create_enchantment_industry:printer",
                                                    new BlockPos(5, 4, 9),
                                                    null),
                                            new AddonSample(
                                                    "create_new_age:stirling_engine",
                                                    new BlockPos(8, 4, 9),
                                                    "org.antarcticgardens.cna.client.render.StirlingEngineVisual"))
                                    .filter(
                                            sample ->
                                                    FabricLoader.getInstance()
                                                            .isModLoaded(
                                                                    sample.block()
                                                                            .substring(
                                                                                    0,
                                                                                    sample.block()
                                                                                            .indexOf(
                                                                                                    ':')))))
                    .toList();

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(
                client -> {
                    if (org.lwjgl.glfw.GLFW.glfwGetWindowAttrib(
                                    client.getWindow().handle(), org.lwjgl.glfw.GLFW.GLFW_VISIBLE)
                            != org.lwjgl.glfw.GLFW.GLFW_FALSE)
                        throw new IllegalStateException("Client tests require a hidden window");
                });
        context.runOnClient(client -> client.options.fov().set(70));
        if (Boolean.getBoolean("bridge.clientTest.visualInitialization")) {
            VisualInitializationScene.run(context);
            System.out.println("BRIDGE_CLIENT_TEST_PASSED");
            return;
        }
        if (Boolean.getBoolean("bridge.clientTest.headlamps")) {
            HeadlampScene.run(context);
            System.out.println("BRIDGE_CLIENT_TEST_PASSED");
            return;
        }
        if (Boolean.getBoolean("bridge.clientTest.waterWheels")) {
            WaterWheelScene.run(context);
            System.out.println("BRIDGE_CLIENT_TEST_PASSED");
            return;
        }
        if (Boolean.getBoolean("bridge.clientTest.dumpRuntimeBytecode")) {
            context.runOnClient(client -> OptimizationChecks.run());
        }
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            server.runCommand("fill -12 3 -3 12 3 10 minecraft:stone");
            AddonCompatibilityChecks.place(server);
            server.runCommand("setblock 0 4 0 create:creative_motor[facing=south]");
            server.runCommand("setblock 0 4 1 create:shaft[axis=z]");
            server.runCommand("setblock 0 4 2 create:cogwheel[axis=z]");
            server.runCommand(
                    "setblock -10 4 0 create:andesite_door[half=lower,facing=south,hinge=left]");
            server.runCommand(
                    "setblock -10 5 0 create:andesite_door[half=upper,facing=south,hinge=left]");
            for (AddonSample sample : SAMPLES) {
                BlockPos position = sample.position();
                server.runCommand(
                        "setblock "
                                + position.getX()
                                + ' '
                                + position.getY()
                                + ' '
                                + position.getZ()
                                + ' '
                                + sample.block());
            }
            boolean ntm = FabricLoader.getInstance().isModLoaded("hbm");
            BlockPos[] ntmCores = ntm ? placeNtmMachines(world.getServer()) : new BlockPos[0];
            server.runCommand("tp @a 0 8 12 180 25");
            // The server sends a circular view; waiting for a full square can stall with Sodium.
            world.getConnection().waitForChunksRender(false, 600);
            context.waitFor(client -> !client.level.getBlockState(new BlockPos(0, 4, 2)).isAir());
            for (BlockPos core : ntmCores) {
                context.waitFor(
                        client ->
                                client.level.getBlockEntity(core) != null
                                        && BuiltInRegistries.BLOCK
                                                .getKey(client.level.getBlockState(core).getBlock())
                                                .getNamespace()
                                                .equals("hbm"));
            }
            context.waitFor(
                    client ->
                            VisualizationManager.getOrThrow(client.level)
                                            .blockEntities()
                                            .visualCount()
                                    > 0);
            if (ntm) {
                context.waitFor(client -> ntmVisualsPresent());
            }
            context.runOnClient(
                    client -> {
                        checkBackend("before_reload");
                    });
            context.waitTicks(40);
            context.waitFor(client -> sampleVisualsReady());
            context.runOnClient(client -> checkSamples("before_reload"));
            AddonCompatibilityChecks.check(context, server, "before_reload");
            checkFoldingDoor(context, server, "before_reload");
            if (ntm) {
                context.waitFor(client -> ntmVisualsPresent());
            }
            var before = context.takeScreenshot("bridge-addons-before-reload");
            if (ntm) {
                SceneAssertions.assertNtmBodies(before);
            }
            context.runOnClient(client -> SceneAssertions.resetMeshDraws());
            var reload = context.computeOnClient(client -> client.reloadResourcePacks());
            context.waitFor(client -> reload.isDone());
            reload.join();
            context.waitTicks(40);
            context.waitFor(client -> sampleVisualsReady());
            context.runOnClient(client -> checkSamples("after_reload"));
            AddonCompatibilityChecks.check(context, server, "after_reload");
            checkFoldingDoor(context, server, "after_reload");
            if (ntm) {
                context.waitFor(client -> ntmVisualsPresent());
            }
            context.runOnClient(
                    client -> {
                        checkBackend("after_reload");
                        if (VisualizationManager.getOrThrow(client.level)
                                        .blockEntities()
                                        .visualCount()
                                == 0) {
                            throw new AssertionError(
                                    "No block-entity visuals after resource reload");
                        }
                    });
            var after = context.takeScreenshot("bridge-addons-after-reload");
            if (ntm) {
                SceneAssertions.assertNtmBodies(after);
            }
        }
        AddonCompatibilityChecks.checkShutdownOwnership(context);
        System.out.println("BRIDGE_CLIENT_TEST_PASSED");
    }

    private static Map<?, ?> sampleVisuals() {
        var client = Minecraft.getInstance();
        var storage =
                ((VisualManagerImpl<?, ?>)
                                VisualizationManager.getOrThrow(client.level).blockEntities())
                        .getStorage();
        return ((NativeVisualStorageAccess) storage).createBridge$visuals();
    }

    private static void checkFoldingDoor(
            ClientGameTestContext context, TestServerContext server, String stage) {
        context.waitFor(
                client -> {
                    Object visual = sampleVisuals().get(client.level.getBlockEntity(FOLDING_DOOR));
                    return visual != null
                            && visual.getClass()
                                    .getName()
                                    .equals(
                                            "com.zurrtum.create.client.content.decoration.slidingDoor.SlidingDoorVisual$FoldingVisual");
                });
        for (boolean open : new boolean[] {true, false}) {
            server.runCommand(
                    "setblock -9 4 0 " + (open ? "minecraft:redstone_block" : "minecraft:air"));
            context.waitFor(
                    client ->
                            client.level
                                            .getBlockState(FOLDING_DOOR)
                                            .getValue(BlockStateProperties.OPEN)
                                    == open);
            context.waitTicks(20);
        }
        context.runOnClient(
                client -> {
                    Object visual = sampleVisuals().get(client.level.getBlockEntity(FOLDING_DOOR));
                    if (visual == null)
                        throw new AssertionError(
                                "Folding door visual missing after animation at " + stage);
                    System.out.println(
                            "BRIDGE_FOLDING_DOOR "
                                    + stage
                                    + " opened_and_closed visual="
                                    + visual.getClass().getName());
                });
    }

    private static boolean sampleVisualsReady() {
        var client = Minecraft.getInstance();
        Map<?, ?> visuals = sampleVisuals();
        for (AddonSample sample : SAMPLES) {
            if (sample.visual() == null) continue;
            var blockEntity = client.level.getBlockEntity(sample.position());
            Object visual = visuals.get(blockEntity);
            if (visual == null || !visual.getClass().getName().equals(sample.visual()))
                return false;
        }
        return true;
    }

    private static void checkSamples(String stage) {
        var client = Minecraft.getInstance();
        Map<?, ?> visuals = sampleVisuals();
        for (AddonSample sample : SAMPLES) {
            BlockPos position = sample.position();
            String actual =
                    BuiltInRegistries.BLOCK
                            .getKey(client.level.getBlockState(position).getBlock())
                            .toString();
            if (!actual.equals(sample.block()))
                throw new AssertionError(
                        "Wrong addon sample at "
                                + position
                                + ": expected "
                                + sample.block()
                                + ", got "
                                + actual);
            var blockEntity = client.level.getBlockEntity(position);
            Object visual = visuals.get(blockEntity);
            if (sample.visual() != null
                    && (blockEntity == null
                            || VisualizerRegistry.getVisualizer(blockEntity.getType()) == null
                            || visual == null
                            || !visual.getClass().getName().equals(sample.visual()))) {
                throw new AssertionError(
                        "Expected native visual "
                                + sample.visual()
                                + " for "
                                + actual
                                + " at "
                                + stage);
            }
            System.out.println(
                    "BRIDGE_ADDON_SAMPLE "
                            + stage
                            + " block="
                            + actual
                            + " block_entity="
                            + (blockEntity == null ? "none" : blockEntity.getClass().getName())
                            + " visualizer="
                            + (blockEntity != null
                                    && VisualizerRegistry.getVisualizer(blockEntity.getType())
                                            != null)
                            + " visual="
                            + (visual == null ? "none" : visual.getClass().getName()));
        }
    }

    private static void checkBackend(String stage) {
        var device = RenderSystem.getDevice().getDeviceInfo();
        String expected = System.getProperty("bridge.clientTest.graphicsBackend", "opengl");
        if (!expected.equalsIgnoreCase(device.backendName())) {
            throw new AssertionError(
                    "Requested " + expected + " but Minecraft uses " + device.backendName());
        }
        if (!BackendManager.isBackendOn()) {
            throw new AssertionError("CrankShaft disabled at " + stage);
        }
        String backend = Backend.REGISTRY.getIdOrThrow(BackendManager.currentBackend()).toString();
        String expectedBackend = System.getProperty("bridge.clientTest.crankshaftBackend");
        if (!backend.equals(expectedBackend)) {
            throw new AssertionError(
                    "Requested " + expectedBackend + " but CrankShaft uses " + backend);
        }
        String terrain = BackendConfig.INSTANCE.terrainMode().token();
        if (!terrain.equals(System.getProperty("bridge.clientTest.terrainMode"))) {
            throw new AssertionError("Unexpected CrankShaft terrain mode: " + terrain);
        }
        if (backend.endsWith("mesh_shader")
                && (terrain.equals("full") || terrain.equals("opaque"))) {
            SceneAssertions.assertMeshDraws(backend);
        }
        System.out.println(
                "BRIDGE_CLIENT_BACKEND "
                        + stage
                        + " api="
                        + device.backendName()
                        + " native="
                        + backend
                        + " terrain="
                        + terrain
                        + " device="
                        + device.name()
                        + " driver="
                        + device.driverInfo());
        if (Boolean.getBoolean("bridge.clientTest.dumpRuntimeBytecode")) {
            var manager = VisualizationManager.getOrThrow(Minecraft.getInstance().level);
            var storage = ((VisualManagerImpl<?, ?>) manager.blockEntities()).getStorage();
            System.out.println(
                    "BRIDGE_RUNTIME_VISUALS "
                            + stage
                            + ' '
                            + storage.getAllVisuals().stream()
                                    .map(visual -> visual.getClass().getName())
                                    .sorted()
                                    .distinct()
                                    .collect(Collectors.joining(",")));
        }
        if (FabricLoader.getInstance().isModLoaded("hbm")) {
            if (!ntmVisualsPresent()) {
                throw new AssertionError("NTM machine visuals missing at " + stage);
            }
            System.out.println("BRIDGE_NTM_VISUALS " + stage + " StirlingVisual,PressVisual");
        }
    }

    private static boolean ntmVisualsPresent() {
        var manager = VisualizationManager.getOrThrow(Minecraft.getInstance().level);
        var storage = ((VisualManagerImpl<?, ?>) manager.blockEntities()).getStorage();
        Set<String> visuals =
                storage.getAllVisuals().stream()
                        .map(visual -> visual.getClass().getName())
                        .collect(Collectors.toSet());
        return visuals.contains("com.hbm.client.render.flywheel.StirlingVisual")
                && visuals.contains("com.hbm.client.render.flywheel.PressVisual");
    }

    private static BlockPos[] placeNtmMachines(TestServerContext server) {
        return server.computeOnServer(
                instance -> {
                    var level = instance.overworld();
                    var player = instance.getPlayerList().getPlayers().getFirst();
                    float yaw = player.getYRot();
                    player.setYRot(0);
                    try {
                        String[] ids = {"hbm:machine_stirling_creative", "hbm:machine_press"};
                        BlockPos[] cores = new BlockPos[ids.length];
                        for (int index = 0; index < ids.length; index++) {
                            var block =
                                    BuiltInRegistries.BLOCK.getValue(Identifier.parse(ids[index]));
                            BlockPos position = new BlockPos(index * 5 + 3, 4, 0);
                            var state = block.defaultBlockState();
                            level.setBlock(position, state, 3);
                            block.setPlacedBy(level, position, state, player, new ItemStack(block));
                            int height =
                                    (Integer)
                                            block.getClass()
                                                    .getMethod("getHeightOffset")
                                                    .invoke(block);
                            int offset =
                                    (Integer) block.getClass().getMethod("getOffset").invoke(block);
                            Direction direction =
                                    (Direction)
                                            block.getClass()
                                                    .getMethod("getDirModified", Direction.class)
                                                    .invoke(block, Direction.NORTH);
                            cores[index] = position.above(height).relative(direction, -offset);
                        }
                        return cores;
                    } catch (ReflectiveOperationException exception) {
                        throw new AssertionError(
                                "Cannot locate NTM machine cores after placement", exception);
                    } finally {
                        player.setYRot(yaw);
                    }
                });
    }
}
