package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.MigrationFileSystem;
import net.fabricmc.loader.api.ModContainer;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Keeps resource-pack roots and class-tweaker lookup consistent with Knot's demand-driven streams.
 */
public final class ModRootInstaller {
    public void install(Collection<ModContainer> mods, DemandMigration migration) throws Exception {
        var sources = migration.sources();
        for (ModContainer mod : mods) {
            List<Path> roots = mod.getRootPaths();
            List<Path> viewed = new ArrayList<>();
            boolean changed = false;
            for (Path root : roots) {
                DemandMigration.Source source = null;
                if (root.toUri().getScheme().equals("jar")) {
                    String uri = root.toUri().getRawSchemeSpecificPart();
                    source =
                            sources.get(
                                    Path.of(URI.create(uri.substring(0, uri.indexOf("!/"))))
                                            .toAbsolutePath()
                                            .normalize());
                }
                viewed.add(source == null ? root : MigrationFileSystem.root(root, source));
                changed |= source != null;
            }
            if (changed)
                KnotClasspathInstaller.field(mod.getClass(), "roots").set(mod, List.copyOf(viewed));
        }
    }
}
