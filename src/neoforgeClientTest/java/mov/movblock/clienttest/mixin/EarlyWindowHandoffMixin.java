package mov.movblock.clienttest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Keeps the SDL game window hidden when NeoForge completes its early-window handoff. */
@Pseudo
@Mixin(
        targets = "net.neoforged.neoforge.client.loading.earlydisplay.EarlyWindowHandoff",
        remap = false)
public abstract class EarlyWindowHandoffMixin {
    @Redirect(
            method = "completeWindowHandoff",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/sdl/SDLVideo;SDL_ShowWindow(J)Z"),
            require = 1)
    private static boolean createBridge$stayHidden(long window) {
        return true;
    }
}
