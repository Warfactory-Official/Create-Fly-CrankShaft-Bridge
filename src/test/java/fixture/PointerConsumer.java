package fixture;

public class PointerConsumer {
    public static Runnable initializer;

    public static void batch(PointerFixture instance) {
        instance.x = 4;
        instance.y = 5;
        instance.z = 6;
    }

    public static void alias(PointerFixture instance) {
        PointerFixture alias = instance;
        alias.x = 4;
        instance.y = 5;
        alias.z = 6;
    }

    public static void readAndWrite(PointerFixture instance) {
        instance.x += 1;
        instance.y += 2;
        instance.z += instance.x;
    }

    public static void distinct(PointerFixture first, PointerFixture second) {
        first.x = 1;
        second.x = 2;
        first.y = 3;
        second.y = 4;
    }

    public static void reassign(PointerFixture instance, PointerFixture replacement) {
        instance.x = 5;
        instance = replacement;
        instance.y = 6;
        instance.z = 7;
    }

    public static void callback(PointerFixture instance, Runnable relocation) {
        instance.x = 1;
        relocation.run();
        instance.y = 2;
        instance.z = 3;
    }

    public static void branch(PointerFixture instance, boolean relocate, Runnable relocation) {
        instance.x = 1;
        if (relocate) relocation.run();
        instance.y = 2;
        instance.z = 3;
    }

    public static void handler(PointerFixture instance, Runnable relocation) {
        try {
            instance.x = 1;
            relocation.run();
            instance.y = 2;
        } catch (IllegalStateException exception) {
            instance.y = 3;
            instance.z = 4;
        }
    }

    public static float loop(PointerFixture instance, Runnable relocation) {
        float sum = 0;
        for (int i = 0; i < 3; i++) {
            instance.x = i;
            instance.y = i + 1;
            sum += instance.x;
            relocation.run();
        }
        return sum;
    }

    public static void classInitialization(PointerFixture instance) {
        instance.x = 1;
        instance.y = LazyValue.VALUE;
        instance.z = 3;
    }

    public static float allocationInitialization(PointerFixture instance) {
        instance.x = 1;
        return new LazyObject(instance.x + instance.y).value;
    }

    private static class LazyValue {
        static final int VALUE = initialize();

        private static int initialize() {
            initializer.run();
            return 2;
        }
    }

    private static class LazyObject {
        static {
            initializer.run();
        }

        final float value;

        LazyObject(float value) {
            this.value = value;
        }
    }
}
