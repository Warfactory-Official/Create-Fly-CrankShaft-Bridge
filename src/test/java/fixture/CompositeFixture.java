package fixture;

import com.zurrtum.create.client.flywheel.api.instance.InstanceWriter;
import com.zurrtum.create.client.flywheel.lib.util.ExtraMemoryOps;
import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.lib.instance.AbstractInstance;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.lwjgl.system.MemoryUtil;

public class CompositeFixture extends AbstractInstance {
    public final Matrix4f pose = new Matrix4f();
    public final Quaternionf rotation = new Quaternionf();
    public float progress = 0.25f;

    public CompositeFixture(InstanceHandle handle) {
        super(null, handle);
    }

    public void change(float delta) {
        Matrix4f local = pose;
        local.translate(delta, 2, 3).rotateZ(0.3f);
        Quaternionf q = rotation;
        q.rotationX(0.5f).normalize();
        progress += delta;
    }

    public void branch(boolean forward) {
        if (forward) {
            pose.scale(2, 3, 4);
        } else {
            pose.identity();
        }
    }

    public Matrix4f copy() {
        return new Matrix4f(pose);
    }

    public void setQuaternionComponents() {
        rotation.x = 0.75f;
        rotation.w = 0.25f;
    }

    public void orientationFrom(Matrix4fc matrix) {
        rotation.setFromUnnormalized(matrix);
    }

    public CompositeFixture setTransform(Matrix4fc value) {
        pose.set(value);
        return this;
    }

    public void centered(float angle) {
        pose.translate(.5f, .5f, .5f).rotateX(angle).translate(-.5f, -.5f, -.5f);
    }

    public void observed(Runnable observer) {
        pose.translate(1, 2, 3);
        observer.run();
        pose.translate(4, 5, 6).rotateX(.2f);
    }

    public void borrowedObserver(Matrix4fc observer) {
        pose.translate(1, 2, 3);
        pose.mul(observer);
        pose.translate(4, 5, 6);
    }

    public void separateStatements(float angle) {
        pose.translate(.5f, .5f, .5f);
        pose.rotateX(angle);
        pose.translate(-.5f, -.5f, -.5f);
    }

    public void divideBetweenMutations(int divisor) {
        pose.translate(1, 2, 3);
        int amount = 4 / divisor;
        pose.translate(amount, 5, 6);
    }

    public void arrayBetweenMutations(float[] values, int index) {
        pose.translate(1, 2, 3);
        float amount = values[index];
        pose.translate(amount, 5, 6);
    }

    public void castBetweenMutations(Object value) {
        pose.translate(1, 2, 3);
        String unused = (String) value;
        pose.translate(4, 5, 6);
    }

    public void caughtDivision(int divisor, Runnable observer) {
        try {
            pose.translate(1, 2, 3);
            int amount = 4 / divisor;
            pose.translate(amount, 5, 6);
        } catch (ArithmeticException exception) {
            observer.run();
        }
    }

    public void resetObjects() {
        pose.identity();
        rotation.identity();
    }

    public static void distinctOwners(CompositeFixture first, CompositeFixture second) {
        first.pose.translate(1, 2, 3);
        second.pose.translate(4, 5, 6);
        first.pose.rotateX(.2f);
    }

    public static InstanceWriter<CompositeFixture> writer() {
        return CompositeFixture::write;
    }

    private static void write(long pointer, CompositeFixture instance) {
        ExtraMemoryOps.putMatrix4f(pointer, instance.pose);
        ExtraMemoryOps.putQuaternionf(pointer + 64, instance.rotation);
        MemoryUtil.memPutFloat(pointer + 80, instance.progress);
    }
}
