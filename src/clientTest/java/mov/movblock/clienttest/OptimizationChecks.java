package mov.movblock.clienttest;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.api.instance.InstanceType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.system.MemoryUtil;

/** Exercises specialized runtime definitions and their observer boundaries. */
final class OptimizationChecks {
    private OptimizationChecks() {}

    static void run() {
        long first = MemoryUtil.nmemAllocChecked(256), second = MemoryUtil.nmemAllocChecked(256);
        try {
            MemoryUtil.memSet(first, 0, 256);
            MemoryUtil.memSet(second, 0, 256);
            Handle handle = new Handle(first);
            Class<?> type =
                    Class.forName("mov.movblock.compat.flywheel.lib.instance.TransformedInstance");
            Object instance =
                    type.getConstructor(InstanceType.class, InstanceHandle.class)
                            .newInstance(null, handle);
            type.getMethod("setIdentityTransform").invoke(instance);
            int before = handle.queries;
            type.getMethod("rotateXCentered", float.class).invoke(instance, .35f);
            require(handle.queries - before == 1, "Centered rotation queries");
            Matrix4f centered =
                    new Matrix4f()
                            .translate(.5f, .5f, .5f)
                            .rotateX(.35f)
                            .translate(-.5f, -.5f, -.5f);
            matrix(first + 12, centered);
            type.getMethod("setIdentityTransform").invoke(instance);
            before = handle.queries;
            type.getMethod(
                            "rotateTo",
                            float.class,
                            float.class,
                            float.class,
                            float.class,
                            float.class,
                            float.class)
                    .invoke(instance, 0f, 1f, 0f, 0f, 0f, -1f);
            require(handle.queries - before == 1, "Primitive rotation queries");
            matrix(
                    first + 12,
                    new Matrix4f().rotate(new Quaternionf().rotationTo(0, 1, 0, 0, 0, -1)));
            type.getMethod("setIdentityTransform").invoke(instance);
            before = handle.queries;
            type.getMethod(
                            "createBridge$translateCenterRotateTranslate",
                            Vec3i.class,
                            Direction.class,
                            Direction.class,
                            float.class,
                            float.class,
                            float.class)
                    .invoke(
                            instance,
                            new BlockPos(2, 3, 4),
                            Direction.UP,
                            Direction.NORTH,
                            0f,
                            -.25f,
                            0f);
            require(handle.queries - before == 1, "Fused transform queries");
            matrix(
                    first + 12,
                    new Matrix4f()
                            .translate(2, 3, 4)
                            .translate(.5f, .5f, .5f)
                            .rotate(new Quaternionf().rotationTo(0, 1, 0, 0, 0, -1))
                            .translate(0, -.25f, 0));

            Class<?> scroll =
                    Class.forName(
                            "com.zurrtum.create.client.content.processing.burner.ScrollInstance");
            Object scrolling =
                    scroll.getConstructor(InstanceType.class, InstanceHandle.class)
                            .newInstance(null, handle);
            before = handle.queries;
            scroll.getMethod("position", Vec3i.class).invoke(scrolling, new BlockPos(7, 8, 9));
            require(handle.queries - before == 1, "Coordinate fast-path queries");
            require(
                    MemoryUtil.memGetFloat(first + 12) == 7
                            && MemoryUtil.memGetFloat(first + 16) == 8
                            && MemoryUtil.memGetFloat(first + 20) == 9,
                    "Coordinate values");
            Vec3i observing =
                    new Vec3i(11, 12, 13) {
                        @Override
                        public int getY() {
                            require(
                                    MemoryUtil.memGetFloat(first + 12) == 11,
                                    "Getter observes preceding write");
                            MemoryUtil.memCopy(first, second, 256);
                            handle.pointer = second;
                            return super.getY();
                        }
                    };
            before = handle.queries;
            scroll.getMethod("position", Vec3i.class).invoke(scrolling, observing);
            require(handle.queries - before == 3, "Custom getter query boundaries");
            require(
                    MemoryUtil.memGetFloat(first + 16) == 8
                            && MemoryUtil.memGetFloat(second + 16) == 12
                            && MemoryUtil.memGetFloat(second + 20) == 13,
                    "Getter relocation values");
            handle.pointer = first;
            Class<?> shift =
                    Class.forName("com.zurrtum.create.client.catnip.render.SpriteShiftEntry");
            Object spriteShift = shift.getConstructor().newInstance();
            Identifier stone = Identifier.parse("minecraft:block/stone");
            shift.getMethod("set", Identifier.class, Identifier.class)
                    .invoke(spriteShift, stone, stone);
            Class<?> stitched =
                    Class.forName("com.zurrtum.create.client.catnip.render.StitchedSprite");
            var spriteField = stitched.getDeclaredField("sprite");
            spriteField.setAccessible(true);
            var atlas =
                    (TextureAtlas)
                            Minecraft.getInstance()
                                    .getTextureManager()
                                    .getTexture(TextureAtlas.LOCATION_BLOCKS);
            Object sprite = atlas.getSprite(stone);
            for (String fieldName : new String[] {"original", "target"}) {
                var field = shift.getDeclaredField(fieldName);
                field.setAccessible(true);
                spriteField.set(field.get(spriteShift), sprite);
            }
            require(
                    (Boolean) shift.getMethod("createBridge$stableSprites").invoke(spriteShift),
                    "Stable sprite proof");
            before = handle.queries;
            scroll.getMethod("setSpriteShift", shift, float.class, float.class)
                    .invoke(scrolling, spriteShift, .5f, .5f);
            require(handle.queries - before == 1, "Sprite pointer reuse");
            Class<?> posed =
                    Class.forName("mov.movblock.compat.flywheel.lib.instance.PosedInstance");
            Object posedInstance =
                    posed.getConstructor(InstanceType.class, InstanceHandle.class)
                            .newInstance(null, handle);
            before = handle.queries;
            posed.getMethod("setIdentityTransform").invoke(posedInstance);
            require(handle.queries - before == 1, "Pose/normal address sharing");
            matrix(first + 12, new Matrix4f());
            require(
                    MemoryUtil.memGetFloat(first + 76) == 1
                            && MemoryUtil.memGetFloat(first + 92) == 1
                            && MemoryUtil.memGetFloat(first + 108) == 1,
                    "Normal identity values");
            before = handle.queries;
            posed.getMethod("setZeroTransform").invoke(posedInstance);
            require(handle.queries - before == 1, "Zero pose/normal address sharing");
            matrix(first + 12, new Matrix4f().zero());
            System.out.println(
                    "BRIDGE_OPTIMIZATION_CHECKS_PASSED centered=1 rotation=1 fused=1 coordinates=1 sprite=1 pose_normal=1 custom=3");
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Runtime optimization checks failed", exception);
        } finally {
            MemoryUtil.nmemFree(second);
            MemoryUtil.nmemFree(first);
        }
    }

    private static void matrix(long pointer, Matrix4f matrix) {
        float[] values = matrix.get(new float[16]);
        for (int i = 0; i < 16; i++)
            require(
                    Float.floatToIntBits(values[i])
                            == Float.floatToIntBits(MemoryUtil.memGetFloat(pointer + i * 4L)),
                    "Matrix component " + i);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Handle implements InstanceHandle {
        long pointer;
        int queries;

        Handle(long pointer) {
            this.pointer = pointer;
        }

        @Override
        public long slabPtr() {
            queries++;
            return pointer;
        }

        @Override
        public void setChanged() {}

        @Override
        public void setDeleted() {}

        @Override
        public boolean isVisible() {
            return true;
        }

        @Override
        public void setVisible(boolean visible) {}
    }
}
