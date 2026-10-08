package fixture;

import com.zurrtum.create.client.flywheel.api.instance.InstanceWriter;
import com.zurrtum.create.client.flywheel.lib.util.ExtraMemoryOps;
import org.lwjgl.system.MemoryUtil;

public class ScalarFixture {
    private long pointer;
    public float speed;
    public int count;
    public byte shade;
    public long wide;
    public double factor;
    public short precision;
    public int packedOverlay;

    public ScalarFixture(long pointer) {
        this.pointer = pointer;
        speed = 7;
        count = 2;
        shade = 3;
        wide = 99;
        factor = 0.5;
        precision = 12;
        packedOverlay = 0xABCDFEDC;
    }

    public long slabPtr() {
        return pointer;
    }

    public void movePointer(long pointer) {
        this.pointer = pointer;
    }

    public void advance(boolean forward) {
        if (forward) {
            speed += 2;
            count++;
            wide += 5;
        } else {
            speed -= 3;
            count--;
            wide -= 7;
        }
        shade++;
        factor *= 2;
        precision += 4;
    }

    public float speed() {
        return speed;
    }

    public long wide() {
        return wide;
    }

    public int packedOverlay() {
        return packedOverlay;
    }

    public void invertOverlayHighHalf() {
        packedOverlay ^= 0xFFFF0000;
    }

    public static InstanceWriter<ScalarFixture> writer() {
        return ScalarFixture::write;
    }

    public static void write(long pointer, ScalarFixture instance) {
        MemoryUtil.memPutFloat(pointer, instance.speed);
        MemoryUtil.memPutInt(pointer + 4, instance.count);
        MemoryUtil.memPutByte(pointer + 8, instance.shade);
        MemoryUtil.memPutLong(pointer + 16, instance.wide);
        MemoryUtil.memPutDouble(pointer + 24, instance.factor);
        MemoryUtil.memPutShort(pointer + 32, instance.precision);
        ExtraMemoryOps.put2x16(pointer + 40, instance.packedOverlay);
    }

    public static void opaqueWrite(long pointer, ScalarFixture instance) {
        MemoryUtil.memPutInt(pointer, Float.floatToIntBits(instance.speed));
    }
}
