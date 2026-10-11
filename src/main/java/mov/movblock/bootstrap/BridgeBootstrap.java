package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.api.ModContainer;

import java.io.IOException;

/**
 * Loader constructs language adapters during freeze, before class tweakers and Mixin bootstrap,
 * making the constructor the installation point for demand-driven resource views.
 */
public final class BridgeBootstrap implements LanguageAdapter {
    public BridgeBootstrap() {
        FabricLoader loader = FabricLoader.getInstance();
        try {
            var inputs = new ModInputs().discover(loader.getAllMods());
            var migration =
                    new DemandMigration(inputs.mods(), inputs.create(), inputs.crankshaft());
            try {
                ClassLoader knot = getClass().getClassLoader();
                migration.installReceiverVerifier(knot);
                new KnotClasspathInstaller().install(knot, migration);
                new ModRootInstaller().install(loader.getAllMods(), migration);
                Runtime.getRuntime()
                        .addShutdownHook(
                                new Thread(
                                        () -> {
                                            try {
                                                migration.close();
                                            } catch (IOException failure) {
                                                System.getLogger(BridgeBootstrap.class.getName())
                                                        .log(
                                                                System.Logger.Level.WARNING,
                                                                "Cannot close migration resources",
                                                                failure);
                                            }
                                        },
                                        "create-crankshaft-bridge-close"));
            } catch (Exception failure) {
                try {
                    migration.close();
                } catch (IOException closing) {
                    failure.addSuppressed(closing);
                }
                throw failure;
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot install the Create Fly migration", exception);
        }
    }

    @Override
    public <T> T create(ModContainer mod, String value, Class<T> type)
            throws LanguageAdapterException {
        throw new LanguageAdapterException(
                "The bridge bootstrap adapter does not instantiate mod entrypoints");
    }
}
