package mov.movblock.clienttest;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.engine_room.flywheel.api.backend.Backend;
import dev.engine_room.flywheel.api.backend.BackendManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Lit/unlit wall and floor lamps, with an opaque occlusion control. */
public final class HeadlampScene {
    public static int submissions;

    private record Sample(BlockPos pos, Direction facing, boolean on) {}

    private static final Sample[] SAMPLES = {
        new Sample(new BlockPos(-2, 5, -2), Direction.SOUTH, false),
        new Sample(new BlockPos(0, 5, -2), Direction.SOUTH, true),
        new Sample(new BlockPos(-2, 4, 2), Direction.UP, false),
        new Sample(new BlockPos(0, 4, 2), Direction.UP, true)
    };

    private HeadlampScene() {}

    static void run(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            server.runCommand("gamerule minecraft:advance_time false");
            server.runCommand("fill -5 3 -4 5 3 6 minecraft:polished_andesite");
            server.runCommand("fill -4 4 -3 3 7 -3 minecraft:gray_concrete");
            for (Sample sample : SAMPLES) {
                BlockPos pos = sample.pos();
                server.runCommand(
                        "setblock "
                                + pos.getX()
                                + " "
                                + pos.getY()
                                + " "
                                + pos.getZ()
                                + " bits_n_bobs:headlamp[facing="
                                + sample.facing().getSerializedName()
                                + ",forced_on="
                                + sample.on()
                                + ",power=0]");
            }
            server.runOnServer(
                    instance -> {
                        try {
                            for (Sample sample : SAMPLES) {
                                var entity = instance.overworld().getBlockEntity(sample.pos());
                                Vec3 local = new Vec3(.5, .5, .5);
                                boolean placed =
                                        (Boolean)
                                                entity.getClass()
                                                        .getMethod(
                                                                "placeHeadlampIntoBlock",
                                                                Vec3.class,
                                                                Direction.class)
                                                        .invoke(entity, local, sample.facing());
                                if (!placed)
                                    throw new AssertionError(
                                            "Headlamp placement rejected at " + sample.pos());
                            }
                        } catch (ReflectiveOperationException exception) {
                            throw new AssertionError(
                                    "Cannot place headlamp through its placement callback",
                                    exception);
                        }
                    });
            server.runCommand("tp @a -0.5 5 1.5 180 15");
            world.getConnection().waitForChunksRender(false, 600);
            context.waitFor(
                    client -> {
                        try {
                            for (Sample sample : SAMPLES) {
                                var entity = client.level.getBlockEntity(sample.pos());
                                if (entity == null) return false;
                                long state =
                                        (Long)
                                                entity.getClass()
                                                        .getMethod("getRenderStateAsLong")
                                                        .invoke(entity);
                                if ((state >>> 4) == 0 || (state & 15) != (sample.on() ? 15 : 0))
                                    return false;
                            }
                            return true;
                        } catch (ReflectiveOperationException exception) {
                            throw new AssertionError(
                                    "Cannot inspect headlamp render state", exception);
                        }
                    });
            context.runOnClient(client -> submissions = 0);
            context.waitTicks(40);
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
                                        System.getProperty(
                                                "bridge.clientTest.crankshaftBackend"))) {
                            throw new AssertionError(
                                    "Unexpected headlamp backend: " + api + " / " + backend);
                        }
                        if (submissions == 0)
                            throw new AssertionError(
                                    "Headlamp renderer did not submit any geometry");
                        System.out.println(
                                "BRIDGE_HEADLAMPS api="
                                        + api
                                        + " backend="
                                        + backend
                                        + " submitted="
                                        + submissions
                                        + " samples=4");
                    });
            SceneAssertions.assertHeadlampWall(
                    context.takeScreenshot("headlamps-wall-front"), true);
            server.runCommand("tp @a -0.5 6 5.5 180 50");
            context.waitTicks(20);
            context.takeScreenshot("headlamps-floor-front");
            server.runCommand("tp @a 4 6 5 135 25");
            context.waitTicks(20);
            context.takeScreenshot("headlamps-oblique");
            server.runCommand("tp @a -0.5 5 -5.5 0 15");
            context.waitTicks(20);
            context.takeScreenshot("headlamps-behind-wall");
            server.runCommand("tp @a -0.5 5 1.5 180 15");
            server.runCommand("fill -4 4 -1 3 7 -1 minecraft:gray_concrete");
            context.waitTicks(20);
            SceneAssertions.assertHeadlampWall(context.takeScreenshot("headlamps-occluded"), false);
            server.runCommand("fill -4 4 -1 3 7 -1 minecraft:air");
            context.waitTicks(20);
            SceneAssertions.assertHeadlampWall(context.takeScreenshot("headlamps-revealed"), true);
            var reload = context.computeOnClient(client -> client.reloadResourcePacks());
            context.waitFor(client -> reload.isDone());
            reload.join();
            context.waitTicks(40);
            SceneAssertions.assertHeadlampWall(
                    context.takeScreenshot("headlamps-after-reload"), true);
        }
    }
}
