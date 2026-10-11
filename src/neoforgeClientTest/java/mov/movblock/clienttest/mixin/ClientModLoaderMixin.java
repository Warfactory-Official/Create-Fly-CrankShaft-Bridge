package mov.movblock.clienttest.mixin;

import net.minecraft.CrashReport;
import net.neoforged.neoforge.client.loading.ClientModLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;

/** Mod-loading failures inside the game layer must not open FML's modal error dialog. */
@Mixin(ClientModLoader.class)
public abstract class ClientModLoaderMixin {
    @Inject(method = "reportFatalError", at = @At("HEAD"), require = 1)
    private static void createBridge$reportToConsole(
            Throwable failure, Path gameDirectory, CrashReport report, CallbackInfo callback) {
        PrintStream output = new PrintStream(new FileOutputStream(FileDescriptor.err), true);
        failure.printStackTrace(output);
        output.flush();
        Runtime.getRuntime().halt(1);
    }
}
