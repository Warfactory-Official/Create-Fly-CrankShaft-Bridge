package mov.movblock.clienttest.mixin;

import mov.movblock.clienttest.GuiTextureLifecycleProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.zurrtum.create.client.catnip.gui.render.GpuTexture")
public class GuiTextureAllocationProbe {
    @Inject(
            method = "create(III)Lcom/zurrtum/create/client/catnip/gui/render/GpuTexture;",
            at = @At("RETURN"))
    private static void bridge$allocated(
            int width, int height, int factor, CallbackInfoReturnable<Object> result) {
        GuiTextureLifecycleProbe.created(result.getReturnValue());
    }

    @Inject(method = "close", at = @At("RETURN"))
    private void bridge$closed(CallbackInfo ci) {
        GuiTextureLifecycleProbe.closed(this);
    }
}
