package mov.movblock.clienttest;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.engine_room.flywheel.api.backend.Backend;
import dev.engine_room.flywheel.api.backend.BackendManager;
import dev.engine_room.flywheel.api.instance.Instance;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.backend.engine.InstanceHandleImpl;
import dev.engine_room.flywheel.backend.engine.indirect.IndirectInstancer;
import dev.engine_room.flywheel.impl.visualization.VisualManagerImpl;
import mov.movblock.clienttest.mixin.NativeVisualStorageAccess;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.lwjgl.system.MemoryUtil;

/** Fixed cameras cover both water wheel sizes and all three rotation axes. */
final class WaterWheelScene {
    private WaterWheelScene() {}

    static void run(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            server.runCommand("fill -12 3 -5 12 3 13 minecraft:stone");
            String[] facings = {"east", "up", "south"};
            String[] axes = {"x", "y", "z"};
            for (int i = 0; i < axes.length; i++) {
                int x = (i - 1) * 7;
                server.runCommand(
                        "setblock " + x + " 7 0 create:water_wheel[facing=" + facings[i] + "]");
                server.runCommand(
                        "setblock " + x + " 7 8 create:large_water_wheel[axis=" + axes[i] + "]");
            }
            server.runCommand("tp @a 0 16 23 180 35");
            world.getConnection().waitForChunksRender(false, 600);
            context.waitTicks(60);
            check(context, "before_reload");
            server.runCommand("tp @a 0.5 10 3 180 55");
            context.waitTicks(20);
            context.takeScreenshot("water-wheel-up-close");
            server.runCommand("tp @a 0.5 12 12 180 50");
            context.waitTicks(20);
            context.takeScreenshot("large-water-wheel-up-close");
            var reload = context.computeOnClient(client -> client.reloadResourcePacks());
            context.waitFor(client -> reload.isDone());
            reload.join();
            server.runCommand("tp @a 0 16 23 180 35");
            context.waitTicks(60);
            check(context, "after_reload");
        }
    }

    private static void check(ClientGameTestContext context, String stage) {
        context.runOnClient(
                client -> {
                    String api = RenderSystem.getDevice().getDeviceInfo().backendName();
                    String backend =
                            Backend.REGISTRY
                                    .getIdOrThrow(BackendManager.currentBackend())
                                    .toString();
                    if (!api.equalsIgnoreCase(
                                    System.getProperty("bridge.clientTest.graphicsBackend"))
                            || !backend.equals(
                                    System.getProperty("bridge.clientTest.crankshaftBackend"))) {
                        throw new AssertionError(
                                "Unexpected wheel scene backend: " + api + " / " + backend);
                    }
                    System.out.println(
                            "BRIDGE_WHEEL_BACKEND "
                                    + stage
                                    + " api="
                                    + api
                                    + " backend="
                                    + backend);
                });
        if (!System.getProperty("bridge.clientTest.crankshaftBackend").equals("flywheel:off")) {
            context.runOnClient(client -> inspect(stage));
        }
        SceneAssertions.assertWaterWheels(context.takeScreenshot("water-wheels-" + stage));
    }

    private static void inspect(String stage) {
        var client = Minecraft.getInstance();
        var manager = VisualizationManager.getOrThrow(client.level);
        var storage = ((VisualManagerImpl<?, ?>) manager.blockEntities()).getStorage();
        var visuals = ((NativeVisualStorageAccess) storage).createBridge$visuals();
        try {
            for (int z : new int[] {0, 8}) {
                for (int x : new int[] {-7, 0, 7}) {
                    Object visual = visuals.get(client.level.getBlockEntity(new BlockPos(x, 7, z)));
                    var field = visual.getClass().getDeclaredField("rotatingModel");
                    field.setAccessible(true);
                    Instance instance = (Instance) field.get(visual);
                    var handle = (InstanceHandleImpl<?>) instance.handle();
                    var instancer = IndirectInstancer.fromState(handle.state);
                    for (var mesh : instancer.recreate.key().model().meshes()) {
                        if (!mesh.material()
                                .depthTest()
                                .compareOp
                                .name()
                                .equals("GREATER_THAN_OR_EQUAL")) {
                            throw new AssertionError(
                                    "Wrong wheel depth comparison at "
                                            + stage
                                            + ": "
                                            + mesh.material().depthTest());
                        }
                    }
                    long ptr = handle.slabPtr();
                    if (MemoryUtil.memGetFloat(ptr + 28) != x
                            || MemoryUtil.memGetFloat(ptr + 32) != 7
                            || MemoryUtil.memGetFloat(ptr + 36) != z) {
                        throw new AssertionError("Wrong native wheel position at " + stage);
                    }
                }
            }
            System.out.println(
                    "BRIDGE_WHEEL_MATERIALS " + stage + " count=6 depth=GREATER_THAN_OR_EQUAL");
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Cannot inspect water wheel instance", exception);
        }
    }
}
