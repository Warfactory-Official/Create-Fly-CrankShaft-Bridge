package mov.movblock.runtime.resource;

import mov.movblock.resources.DemandMigration;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Supplies migration inputs to the resource-pack integration after loader discovery completes. */
public final class BridgeResources {
    private static MigrationSupplier supplier;
    private static State state;

    private BridgeResources() {}

    public static void install(MigrationSupplier migration) {
        supplier = migration;
        state = null;
    }

    static DemandMigration.Source source(String packId) throws IOException {
        var sources = state().sources();
        if (!packId.startsWith("mod/")) return sources.get(packId);
        for (String id : packId.substring("mod/".length()).split(",")) {
            var source = sources.get(id);
            if (source != null) return source;
        }
        return null;
    }

    static Set<String> nativeResources() throws IOException {
        return state().nativeResources();
    }

    private static synchronized State state() throws IOException {
        if (state == null) {
            var migration = supplier.get();
            Map<String, DemandMigration.Source> sources = new LinkedHashMap<>();
            for (var source : migration.sources().values()) {
                sources.put((String) source.metadata().get("id"), source);
            }
            state = new State(Map.copyOf(sources), migration.nativeResources());
        }
        return state;
    }

    @FunctionalInterface
    public interface MigrationSupplier {
        DemandMigration get() throws IOException;
    }

    private record State(
            Map<String, DemandMigration.Source> sources, Set<String> nativeResources) {}
}
