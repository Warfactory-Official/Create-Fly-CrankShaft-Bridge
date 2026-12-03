package mov.movblock.clienttest.mixin;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the SDL test window hidden while rendering. */
@Mixin(Window.class)
public abstract class HeadlessWindowMixin {
    @Shadow @Final private long handle;

    @ModifyArg(
            method = "createWindow",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/mojang/renderpearl/api/device/GpuBackend;createWindow(Ljava/lang/String;IIJ)J"),
            index = 3)
    private long createBridge$hiddenFlags(long flags) {
        return flags | SDLVideo.SDL_WINDOW_HIDDEN | SDLVideo.SDL_WINDOW_NOT_FOCUSABLE;
    }

    @Inject(method = "setMode", at = @At("RETURN"))
    private void createBridge$stayHidden(CallbackInfo ci) {
        SDLVideo.SDL_HideWindow(handle);
    }
}
