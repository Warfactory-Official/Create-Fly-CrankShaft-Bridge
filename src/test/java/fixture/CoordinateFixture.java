package fixture;

import com.zurrtum.create.client.flywheel.api.instance.InstanceWriter;
import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.lib.instance.AbstractInstance;
import net.minecraft.core.Vec3i;
import org.lwjgl.system.MemoryUtil;

public class CoordinateFixture extends AbstractInstance {
    public float x;
    public float y;
    public float z;

    public CoordinateFixture(InstanceHandle handle) {
        super(null, handle);
    }

    public CoordinateFixture position(Vec3i value) {
        x = value.getX();
        y = value.getY();
        z = value.getZ();
        return this;
    }

    public CoordinateFixture position(float x, float y, float z) {
        this.x = x;
        this.y = y;
        this.z = z;
        return this;
    }

    public static InstanceWriter<CoordinateFixture> writer() {
        return CoordinateFixture::write;
    }

    private static void write(long pointer, CoordinateFixture instance) {
        MemoryUtil.memPutFloat(pointer, instance.x);
        MemoryUtil.memPutFloat(pointer + 4, instance.y);
        MemoryUtil.memPutFloat(pointer + 8, instance.z);
    }
}
