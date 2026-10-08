package mov.movblock.clienttest.mixin;

import mov.movblock.clienttest.SceneAssertions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "me.mlbv.meshlet.mesh.vk.VkPrimaryTerrainRasterizer", remap = false)
public class VkMeshTerrainProbe {
    @Inject(
            method = "drawOpaque",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lorg/lwjgl/vulkan/EXTMeshShader;vkCmdDrawMeshTasksIndirectEXT(Lorg/lwjgl/vulkan/VkCommandBuffer;JJII)V"))
    private void bridge$opaqueDraw(CallbackInfo ci) {
        SceneAssertions.vkMeshDraws++;
    }
}
