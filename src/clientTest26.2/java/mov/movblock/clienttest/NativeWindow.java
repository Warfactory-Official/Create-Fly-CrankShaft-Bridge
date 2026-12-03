package mov.movblock.clienttest;

import org.lwjgl.glfw.GLFW;

/** Window visibility assertions for the GLFW client. */
public final class NativeWindow {
    private NativeWindow() {}

    public static void assertHidden(long handle) {
        if (GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_VISIBLE) != GLFW.GLFW_FALSE)
            throw new IllegalStateException("Client tests require a hidden window");
    }
}
