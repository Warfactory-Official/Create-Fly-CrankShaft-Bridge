package fixture;

public class ScalarSubclass extends ScalarFixture {
    public ScalarSubclass(long pointer) {
        super(pointer);
    }

    public void setInheritedSpeed(float speed) {
        this.speed = speed;
    }
}
