package mov.movblock.clienttest.boot;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.startup.Entrypoint;
import net.neoforged.fml.startup.FatalErrorReporting;

/** Starts FML without its early window or modal startup-error dialog. */
public final class HeadlessClient extends Entrypoint {
    private HeadlessClient() {}

    public static void main(String[] args) {
        try (var startupResult = startup(args, true, Dist.CLIENT, true)) {
            var main = createMainMethodCallable(startupResult, "net.minecraft.client.main.Main");
            main.invokeExact(startupResult.loader().getProgramArgs().getArguments());
        } catch (Throwable failure) {
            FatalErrorReporting.reportFatalErrorOnConsole(failure);
            System.err.flush();
            Runtime.getRuntime().halt(1);
        }
    }
}
