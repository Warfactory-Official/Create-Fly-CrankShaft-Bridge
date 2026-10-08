package fixture;

import net.minecraft.core.Vec3i;

public class UnrelatedPositionFixture {
    public int effect;

    public UnrelatedPositionFixture position(Vec3i value) {
        effect = 1;
        return this;
    }

    public UnrelatedPositionFixture position(float x, float y, float z) {
        effect = 2;
        return this;
    }
}
