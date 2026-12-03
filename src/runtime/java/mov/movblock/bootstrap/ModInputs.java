package mov.movblock.bootstrap;

import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.impl.ModContainerImpl;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class ModInputs {
    public record Inputs(List<Path> mods, Path create, Path crankshaft) {
        public Inputs {
            mods = List.copyOf(mods);
        }
    }

    public Inputs discover(Collection<ModContainer> mods) {
        Set<Path> jars = new LinkedHashSet<>();
        Path crankshaft = null;
        Path create = null;
        for (ModContainer mod : mods) {
            String id = mod.getMetadata().getId();
            if (id.equals("fabricloader")
                    || id.equals("create_crankshaft_bridge")
                    || mod.getMetadata().getType().equals("builtin")) {
                continue;
            }
            for (Path source : sourcePaths(mod)) {
                Path path = source.toAbsolutePath().normalize();
                if (id.equals("crankshaft")) {
                    if (crankshaft != null) {
                        throw new IllegalStateException("CrankShaft has multiple code sources");
                    }
                    crankshaft = path;
                } else {
                    jars.add(path);
                    if (id.equals("create")) create = path;
                }
            }
        }
        if (crankshaft == null || create == null) {
            throw new IllegalStateException("Missing original Create Fly or CrankShaft inputs");
        }
        return new Inputs(List.copyOf(jars), create, crankshaft);
    }

    static List<Path> sourcePaths(ModContainer mod) {
        return ((ModContainerImpl) mod).getCodeSourcePaths();
    }
}
