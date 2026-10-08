package fixture;

import com.zurrtum.create.client.flywheel.api.instance.InstanceWriter;
import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.lib.instance.AbstractInstance;
import org.lwjgl.system.MemoryUtil;

public class PublishedInstanceFixture extends AbstractInstance {
    public float speed;

    public PublishedInstanceFixture(InstanceHandle handle) {
        super(null, handle);
        speed = 2;
    }

    public static InstanceWriter<PublishedInstanceFixture> writer() {
        return PublishedInstanceFixture::write;
    }

    private static void write(long pointer, PublishedInstanceFixture instance) {
        MemoryUtil.memPutFloat(pointer, instance.speed);
    }
}
