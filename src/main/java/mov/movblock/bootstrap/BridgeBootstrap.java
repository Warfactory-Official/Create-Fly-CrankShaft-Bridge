package mov.movblock.bootstrap;

import mov.movblock.resources.JarMigration;
import mov.movblock.resources.MetadataJson;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.api.ModContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.ZipFile;

/**
 * Loader constructs language adapters during freeze, before class tweakers and Mixin bootstrap,
 * making the constructor the installation point for the replacement jars.
 */
public final class BridgeBootstrap implements LanguageAdapter {
    public BridgeBootstrap() {
        FabricLoader loader = FabricLoader.getInstance();
        Path directory = loader.getGameDir().resolve(".create-crankshaft-bridge");
        try {
            var inputs = new ModInputs().discover(loader.getAllMods());
            var result =
                    new JarMigration().compile(inputs.consumers(), inputs.crankshaft(), directory);
            verifyParsedEntrypoints(result.replacements());
            ClassLoader knot = getClass().getClassLoader();
            new KnotClasspathInstaller().install(knot, result.replacements());
            new ModRootInstaller().install(loader.getAllMods(), result.replacements());
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot install the Create Fly migration", exception);
        }
    }

    private static void verifyParsedEntrypoints(Map<Path, Path> replacements) throws Exception {
        // Loader parsed these registrations before constructing this adapter; replacing JSON alone
        // cannot update them.
        for (var entry : replacements.entrySet()) {
            try (var original = new ZipFile(entry.getKey().toFile());
                    var migrated = new ZipFile(entry.getValue().toFile())) {
                Map<?, ?> before = readMetadata(original);
                Map<?, ?> after = readMetadata(migrated);
                for (String key : List.of("entrypoints", "languageAdapters")) {
                    if (!Objects.equals(before.get(key), after.get(key))) {
                        throw new IllegalStateException(
                                "Relocated "
                                        + key
                                        + " requires updating already-parsed Loader metadata: "
                                        + entry.getKey());
                    }
                }
            }
        }
    }

    @Override
    public <T> T create(ModContainer mod, String value, Class<T> type)
            throws LanguageAdapterException {
        throw new LanguageAdapterException(
                "The bridge bootstrap adapter does not instantiate mod entrypoints");
    }

    private static Map<?, ?> readMetadata(ZipFile jar) throws Exception {
        try (var stream = jar.getInputStream(jar.getEntry("fabric.mod.json"))) {
            return (Map<?, ?>)
                    MetadataJson.read(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
