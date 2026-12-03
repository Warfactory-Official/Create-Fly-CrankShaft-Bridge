package mov.movblock.neoforge;

import com.electronwill.nightconfig.core.Config;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.GsonJsonReader;
import mov.movblock.resources.MetadataJson;
import mov.movblock.runtime.resource.BridgeResources;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.moddiscovery.ModFile;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import net.neoforged.fml.loading.moddiscovery.ModJarMetadata;
import net.neoforged.fml.loading.moddiscovery.NightConfigWrapper;
import net.neoforged.neoforgespi.locating.IModFile;
import net.neoforged.neoforgespi.locating.IModFileReader;
import net.neoforged.neoforgespi.locating.ModFileDiscoveryAttributes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Supplies discovery metadata while retaining each mod's original contents. */
public final class NeoForgeBridge implements IModFileReader {
    private static final Map<JarContents, NeoForgeInput> inputs = new IdentityHashMap<>();
    private static Path create;
    private static Path target;
    private static DemandMigration migration;

    public NeoForgeBridge() {
        MetadataJson.useReader(GsonJsonReader::new);
        BridgeResources.install(NeoForgeBridge::migration);
    }

    @Override
    public int getPriority() {
        return HIGHEST_SYSTEM_PRIORITY + 1;
    }

    @Override
    public IModFile read(JarContents jar, ModFileDiscoveryAttributes attributes) {
        if (FMLLoader.getCurrent().getDist() != Dist.CLIENT
                || !jar.containsFile(NeoForgeInput.TOML)) return null;
        try {
            Config config = NeoForgeInput.parse(jar);
            List<Config> mods = config.getOrElse("mods", List.of());
            List<String> ids = mods.stream().map(mod -> mod.<String>get("modId")).toList();
            if (ids.contains("crankshaft")) {
                target = jar.getPrimaryPath();
                return null;
            }
            if (attributes.parent() != null && attributes.parent().getId().equals("crankshaft"))
                return null;
            if (ids.contains("minecraft") || ids.contains("neoforge")) return null;
            if (ids.contains("flywheel"))
                throw new IllegalArgumentException(
                        "The NeoForge bridge requires isolated Create: Adapted 0.987 or newer");
            if (ids.contains("create_flywheel")) {
                if (!attributes.parent().getId().equals("create"))
                    throw new IllegalArgumentException(
                            "The NeoForge bridge requires Create: Adapted's bundled Flywheel");
                inputs.get(attributes.parent().getContents()).attachEngine(jar);
                config.set("modLoader", InertFlywheelLanguageLoader.NAME);
                config.set("loaderVersion", "[1,)");
                config.set("mixins", List.of());
                return modFile(jar, config, attributes);
            }
            boolean adapted = ids.contains("create");
            if (adapted
                    && mods.stream()
                            .noneMatch(mod -> mod.<String>get("version").contains("adapted")))
                throw new IllegalArgumentException("The NeoForge bridge requires Create: Adapted");
            NeoForgeInput input = new NeoForgeInput(jar, config, adapted);
            if (adapted) {
                if (create != null)
                    throw new IllegalArgumentException("Multiple Create: Adapted inputs");
                create = input.path();
            }
            inputs.put(jar, input);
            return modFile(jar, config, attributes);
        } catch (IOException exception) {
            throw new UncheckedIOException(
                    "Cannot prepare NeoForge migration: " + jar.getPrimaryPath(), exception);
        }
    }

    private IModFile modFile(
            JarContents jar, Config config, ModFileDiscoveryAttributes attributes) {
        var metadata = new ModJarMetadata();
        var file =
                IModFile.create(
                        jar,
                        metadata,
                        mod -> {
                            var wrapper = new NightConfigWrapper(config);
                            return new ModFileInfo((ModFile) mod, wrapper, wrapper::setFile);
                        },
                        IModFile.Type.MOD,
                        attributes.withReader(this));
        metadata.setModFile(file);
        return file;
    }

    static List<NeoForgeInput> selectedInputs() {
        List<NeoForgeInput> selected = new ArrayList<>();
        for (var file : FMLLoader.getCurrent().getLoadingModList().getAllModFiles()) {
            var input = inputs.get(file.getContents());
            if (input != null) selected.add(input);
        }
        return selected;
    }

    static Set<String> classNames() {
        Set<String> names = new LinkedHashSet<>();
        for (var input : selectedInputs()) {
            for (String entry : input.exported.keySet()) {
                if (entry.endsWith(".class") && !entry.equals("module-info.class"))
                    names.add(entry.substring(0, entry.length() - 6).replace('/', '.'));
            }
        }
        return Set.copyOf(names);
    }

    static Set<String> generatedPackages(Set<String> classes) {
        Set<String> packages = new LinkedHashSet<>();
        String prefix = NamespaceRemapper.ADAPTERS.replace('/', '.');
        for (String name : classes) {
            if (name.startsWith(prefix)) packages.add(name.substring(0, name.lastIndexOf('.')));
        }
        return Set.copyOf(packages);
    }

    static synchronized DemandMigration migration() {
        if (migration == null) {
            try {
                migration = new DemandMigration(selectedInputs(), create, target);
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
        return migration;
    }
}
