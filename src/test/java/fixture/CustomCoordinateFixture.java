package fixture;

import dev.engine_room.flywheel.api.instance.InstanceHandle;
import net.minecraft.core.Vec3i;

public class CustomCoordinateFixture extends CoordinateFixture {
    public CustomCoordinateFixture(InstanceHandle handle) {
        super(handle);
    }

    @Override
    public CustomCoordinateFixture position(Vec3i value) {
        x = 100;
        return this;
    }

    @Override
    public CustomCoordinateFixture position(float x, float y, float z) {
        this.x = 200;
        return this;
    }
}
