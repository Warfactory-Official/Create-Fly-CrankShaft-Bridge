package mov.movblock.clienttest;

import org.lwjgl.sdl.SDLVideo;

/** Window visibility assertions for the SDL client. */
public final class NativeWindow {
    private NativeWindow() {}

    public static void assertHidden(long handle) {
        if ((SDLVideo.SDL_GetWindowFlags(handle) & SDLVideo.SDL_WINDOW_HIDDEN) == 0)
            throw new IllegalStateException("Client tests require a hidden window");
    }
}
