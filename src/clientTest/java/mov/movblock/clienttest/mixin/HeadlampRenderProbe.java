package mov.movblock.clienttest.mixin;

import mov.movblock.clienttest.HeadlampScene;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(
        targets =
                "com.kipti.bnb.content.trinkets.light.headlamp.rendering.pipeline.block_entity.HeadlampBlockEntityRenderer")
public class HeadlampRenderProbe {
    @Inject(
            method =
                    "submit(Lcom/kipti/bnb/content/trinkets/light/headlamp/rendering/pipeline/block_entity/HeadlampBlockEntityRenderer$HeadlampRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At("HEAD"))
    private void bridge$submitted(CallbackInfo ci) {
        HeadlampScene.submissions++;
    }
}
