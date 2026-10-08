package fixture;

import dev.engine_room.flywheel.api.instance.InstanceHandle;

public final class NativeHandle implements InstanceHandle {
    private long pointer;
    private boolean visible = true;
    private int pointerQueries;

    public NativeHandle(long pointer) {
        this.pointer = pointer;
    }

    public void move(long pointer) {
        this.pointer = pointer;
    }

    public int pointerQueries() {
        return pointerQueries;
    }

    @Override
    public long slabPtr() {
        pointerQueries++;
        if (pointer == 0) {
            throw new AssertionError("Constructor queried storage before allocation");
        }
        return pointer;
    }

    @Override
    public void setChanged() {}

    @Override
    public void setDeleted() {}

    @Override
    public boolean isVisible() {
        return visible;
    }

    @Override
    public void setVisible(boolean visible) {
        this.visible = visible;
    }
}
