package mov.movblock.clienttest.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Minecraft creates an invisible GLFW window. Keep it hidden without changing rendering. */
@Mixin(Minecraft.class)
public abstract class HeadlessWindowMixin {
    @Redirect(
            method = "<init>",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwShowWindow(J)V"),
            require = 1)
    private void createBridge$stayHidden(long window) {}
}
