package mov.movblock.clienttest.mixin;

import mov.movblock.clienttest.SceneAssertions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "me.mlbv.meshlet.mesh.gl.GlPrimaryTerrainRasterizer", remap = false)
public class GlMeshTerrainProbe {
    @Inject(
            method = "drawRegions",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lorg/lwjgl/opengl/NVMeshShader;glMultiDrawMeshTasksIndirectNV(JII)V"))
    private void bridge$opaqueDraw(CallbackInfo ci) {
        SceneAssertions.glMeshDraws++;
    }
}
