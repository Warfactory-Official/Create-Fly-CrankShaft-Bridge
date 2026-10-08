package fixture;

public class PublishedConsumer {
    public static float read(PublishedInstanceFixture instance) {
        return instance.speed;
    }

    public static void set(PublishedInstanceFixture instance, float speed) {
        instance.speed = speed;
    }
}
