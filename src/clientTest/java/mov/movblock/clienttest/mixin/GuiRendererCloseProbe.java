package mov.movblock.clienttest.mixin;

import mov.movblock.clienttest.GuiTextureLifecycleProbe;
import net.minecraft.client.gui.render.GuiRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderer.class)
public class GuiRendererCloseProbe {
    @Inject(method = "close", at = @At("RETURN"))
    private void bridge$verifyTextureOwnership(CallbackInfo ci) {
        GuiTextureLifecycleProbe.verifyClosed();
    }
}
