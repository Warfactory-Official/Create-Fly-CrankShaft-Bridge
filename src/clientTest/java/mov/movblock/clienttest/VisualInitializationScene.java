package mov.movblock.clienttest;

import dev.engine_room.flywheel.api.instance.Instance;
import dev.engine_room.flywheel.api.visual.BlockEntityVisual;
import dev.engine_room.flywheel.api.visualization.BlockEntityVisualizer;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.api.visualization.VisualizerRegistry;
import dev.engine_room.flywheel.impl.visualization.VisualManagerImpl;
import dev.engine_room.flywheel.impl.visualization.VisualizationManagerImpl;
import dev.engine_room.flywheel.impl.visualization.storage.BlockEntityStorage;
import mov.movblock.clienttest.mixin.NativeVisualStorageAccess;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;

import java.util.function.Consumer;

/**
 * Forces custom visual factories to run between placement and the first client block-entity tick.
 */
final class VisualInitializationScene {
    private record Sample(String block, BlockPos position, boolean smart, boolean early) {}

    private static final Sample[] SAMPLES = {
        new Sample("create:mechanical_mixer", new BlockPos(0, 4, 0), true, true),
        new Sample("create:shaft", new BlockPos(2, 4, 0), true, false),
        new Sample("createdieselgenerators:pumpjack_bearing", new BlockPos(4, 4, 0), true, false),
        new Sample("minecraft:chest", new BlockPos(6, 4, 0), false, false)
    };

    private VisualInitializationScene() {}

    static void run(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("fill -3 3 -3 9 3 3 minecraft:stone");
            server.runCommand("tp @a 3 8 8 180 25");
            world.getConnection().waitForChunksRender(false, 600);
            context.waitTicks(20);
            context.runOnClient(
                    client -> {
                        var manager =
                                (VisualizationManagerImpl)
                                        VisualizationManager.getOrThrow(client.level);
                        var visualizationContext =
                                manager.syncFrameEngine().createVisualizationContext();
                        var blocks =
                                (VisualManagerImpl<BlockEntity, BlockEntityStorage>)
                                        manager.blockEntities();
                        for (Sample sample : SAMPLES)
                            probe(client, blocks, visualizationContext, sample);
                    });
            for (Sample sample : SAMPLES) {
                BlockPos pos = sample.position();
                server.runCommand("setblock " + pos.getX() + " 4 0 " + sample.block());
            }
            server.runOnServer(
                    running -> {
                        if (animationBehaviour(
                                        running.overworld().getBlockEntity(SAMPLES[0].position()))
                                != null) {
                            throw new AssertionError(
                                    "Client animation behaviour installed on the server");
                        }
                        System.out.println("BRIDGE_CLIENT_BEHAVIOUR_SERVER absent");
                    });
            context.waitTicks(20);
            context.takeScreenshot("visuals-after-placement");
            var reload = context.computeOnClient(client -> client.reloadResourcePacks());
            context.waitFor(client -> reload.isDone());
            reload.join();
            context.waitTicks(20);
            context.runOnClient(
                    client -> {
                        var manager = VisualizationManager.getOrThrow(client.level);
                        var storage =
                                ((VisualManagerImpl<?, ?>) manager.blockEntities()).getStorage();
                        var visuals = ((NativeVisualStorageAccess) storage).createBridge$visuals();
                        for (Sample sample : SAMPLES) {
                            if (sample.smart()
                                    && visuals.get(client.level.getBlockEntity(sample.position()))
                                            == null) {
                                throw new AssertionError(
                                        "Visual missing after reload: " + sample.block());
                            }
                        }
                        System.out.println("BRIDGE_VISUAL_READY after_reload count=3");
                    });
            context.takeScreenshot("visuals-after-reload");
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void probe(
            Minecraft client,
            VisualManagerImpl<BlockEntity, BlockEntityStorage> blocks,
            VisualizationContext context,
            Sample sample) {
        client.level.setBlock(
                sample.position(),
                BuiltInRegistries.BLOCK
                        .getValue(Identifier.parse(sample.block()))
                        .defaultBlockState(),
                3);
        var blockEntity = client.level.getBlockEntity(sample.position());
        var type = (BlockEntityType<BlockEntity>) blockEntity.getType();
        var original = (BlockEntityVisualizer<BlockEntity>) VisualizerRegistry.getVisualizer(type);
        int[] calls = {0};
        // This native implementation has no embedded-engine references and cannot be
        // bytecode-patched.
        VisualizerRegistry.setVisualizer(
                type,
                new BlockEntityVisualizer<BlockEntity>() {
                    @Override
                    public BlockEntityVisual<? super BlockEntity> createVisual(
                            VisualizationContext ctx, BlockEntity entity, float partialTick) {
                        calls[0]++;
                        return sample.smart()
                                ? original.createVisual(ctx, entity, partialTick)
                                : new EmptyVisual();
                    }

                    @Override
                    public boolean skipVanillaRender(BlockEntity entity) {
                        return true;
                    }
                });
        try {
            var smart = Class.forName("com.zurrtum.create.foundation.blockEntity.SmartBlockEntity");
            var initialized = smart.getDeclaredField("initialized");
            initialized.setAccessible(true);
            if (smart.isInstance(blockEntity) != sample.smart()) {
                throw new AssertionError("Wrong lifecycle sample: " + sample.block());
            }
            if (sample.smart()) {
                if (initialized.getBoolean(blockEntity)) {
                    throw new AssertionError("Block entity ticked before probe: " + sample.block());
                }
            }
            Object early = sample.early() ? animationBehaviour(blockEntity) : null;
            if (sample.early()) {
                if (early == null) throw new AssertionError("Missing behaviour before first tick");
                blockEntity.setLevel(client.level);
                if (animationBehaviour(blockEntity) != early)
                    throw new AssertionError("Level reassignment replaced early behaviour");
                BlockEntityRenderer renderer =
                        client.getBlockEntityRenderDispatcher().getRenderer(blockEntity);
                renderer.extractRenderState(
                        blockEntity,
                        renderer.createRenderState(),
                        0,
                        client.gameRenderer.mainCamera().position(),
                        null);
                System.out.println("BRIDGE_VANILLA_RENDERER before_first_tick");
            }
            var visuals = ((NativeVisualStorageAccess) blocks.getStorage()).createBridge$visuals();
            blocks.queueAdd(blockEntity);
            blocks.processQueue(context, 0);
            var visual = visuals.get(blockEntity);
            if (calls[0] == 0 || visual == null) {
                throw new AssertionError("Expected visual construction: " + sample.block());
            }
            if (sample.early()) {
                blockEntity.getClass().getMethod("tick").invoke(blockEntity);
                blocks.processQueue(context, 0);
                if (!initialized.getBoolean(blockEntity)
                        || animationBehaviour(blockEntity) != early) {
                    throw new AssertionError("First tick replaced early client behaviour");
                }
                var behaviours =
                        (java.util.Collection<?>)
                                smart.getMethod("getAllBehaviours").invoke(blockEntity);
                Object[] order = behaviours.toArray();
                if (order[order.length - 1] != early)
                    throw new AssertionError("First tick changed client behaviour callback order");
                blockEntity.setLevel(client.level);
                if (animationBehaviour(blockEntity) != early)
                    throw new AssertionError("Reattachment replaced client behaviour");
            }
            System.out.println(
                    "BRIDGE_VISUAL_READY block="
                            + sample.block()
                            + " early="
                            + sample.early()
                            + " factoryCalls="
                            + calls[0]);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Cannot inspect visual initialization", exception);
        } finally {
            VisualizerRegistry.setVisualizer(type, original);
        }
    }

    private static Object animationBehaviour(BlockEntity blockEntity) {
        try {
            var key =
                    Class.forName(
                                    "com.zurrtum.create.client.foundation.blockEntity.behaviour.animation.AnimationBehaviour")
                            .getField("TYPE")
                            .get(null);
            return blockEntity
                    .getClass()
                    .getMethod(
                            "getBehaviour",
                            Class.forName(
                                    "com.zurrtum.create.foundation.blockEntity.behaviour.BehaviourType"))
                    .invoke(blockEntity, key);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Cannot inspect animation behaviour", exception);
        }
    }

    private static final class EmptyVisual implements BlockEntityVisual<BlockEntity> {
        @Override
        public void update(float partialTick) {}

        @Override
        public void delete() {}

        @Override
        public void collectCrumblingInstances(Consumer<Instance> consumer) {}
    }
}
