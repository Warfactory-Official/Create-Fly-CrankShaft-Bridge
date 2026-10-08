package fixture;

public class StoredBorrowFixture {
    private final BorrowedHelpers.NativeObserver reader;
    private final CompositeFixture instance;

    public StoredBorrowFixture(BorrowedHelpers.NativeObserver reader, CompositeFixture instance) {
        this.reader = keep(reader);
        this.instance = instance;
    }

    public float update() {
        return reader.read(instance.pose);
    }

    private static BorrowedHelpers.NativeObserver keep(BorrowedHelpers.NativeObserver reader) {
        return reader;
    }
}
