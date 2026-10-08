package fixture;

import com.zurrtum.create.client.flywheel.api.instance.InstanceWriter;
import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.lib.instance.AbstractInstance;
import org.lwjgl.system.MemoryUtil;

public class PointerFixture extends AbstractInstance {
    public float x;
    public float y;
    public float z;

    public PointerFixture(InstanceHandle handle) {
        super(null, handle);
    }

    public static InstanceWriter<PointerFixture> writer() {
        return PointerFixture::write;
    }

    private static void write(long pointer, PointerFixture instance) {
        MemoryUtil.memPutFloat(pointer, instance.x);
        MemoryUtil.memPutFloat(pointer + 4, instance.y);
        MemoryUtil.memPutFloat(pointer + 8, instance.z);
    }
}
