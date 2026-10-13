package mov.movblock.clienttest;

import java.util.IdentityHashMap;
import java.util.Map;

public final class GuiTextureLifecycleProbe {
    private static final Map<Object, Throwable> LIVE = new IdentityHashMap<>();

    public static void created(Object texture) {
        LIVE.put(texture, new Throwable("Unretired preview texture allocated here"));
    }

    public static void closed(Object texture) {
        LIVE.remove(texture);
    }

    public static void verifyClosed() {
        for (Throwable allocation : LIVE.values()) allocation.printStackTrace();
        if (!LIVE.isEmpty()) throw new AssertionError("Unretired preview textures: " + LIVE.size());
        System.out.println("BRIDGE_GUI_TEXTURE_OWNERSHIP all_previews_closed");
    }
}
