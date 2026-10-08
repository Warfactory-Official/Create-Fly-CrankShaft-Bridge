package fixture;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.lib.instance.AbstractInstance;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;

public final class BorrowedHelpers {
    public static float mutateComponent(Quaternionfc value) {
        ((Quaternionf) value).x = 1;
        return value.x();
    }

    public static float read(Matrix4fc value) {
        return value.m00();
    }

    public static class Observer {
        public float read(Matrix4fc value) {
            return value.m00();
        }

        public final float finalRead(Matrix4fc value) {
            return value.m00();
        }
    }

    public static final class FinalObserver extends Observer {}

    public static class NativeObserver extends AbstractInstance {
        public NativeObserver(InstanceHandle handle) {
            super(null, handle);
        }

        public float read(Matrix4fc value) {
            return value.m00();
        }

        public final float finalRead(Matrix4fc value) {
            return read(value);
        }

        public NativeObserver other() {
            return new MutatingNativeObserver(handle());
        }

        public float viaOther(Matrix4fc value) {
            return other().read(value);
        }
    }

    public static class MutatingNativeObserver extends NativeObserver {
        public MutatingNativeObserver(InstanceHandle handle) {
            super(handle);
        }

        @Override
        public float read(Matrix4fc value) {
            ((Matrix4f) value).scale(2);
            return value.m00();
        }
    }
}
