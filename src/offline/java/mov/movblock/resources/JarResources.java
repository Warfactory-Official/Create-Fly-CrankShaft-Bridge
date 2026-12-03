package mov.movblock.resources;

import mov.movblock.bytecode.NamespaceRemapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

/** Migrates resource contents and destination entries for an offline input archive. */
public final class JarResources {
    private final ResourceMigration resources;
    private final NamespaceRemapper names;
    private final Set<String> nativeResources;
    private final AddonResources addons;

    JarResources(
            NamespaceRemapper names,
            Set<String> nativeResources,
            Map<String, ResourceMigration.Kind> declarations,
            Map<String, Object> metadata) {
        resources = new ResourceMigration(names, declarations);
        this.names = names;
        this.nativeResources = Set.copyOf(nativeResources);
        addons = new AddonResources(metadata);
    }

    static JarResources forJar(NamespaceRemapper names, Set<String> nativeResources, ZipFile jar)
            throws IOException {
        return forJar(names, nativeResources, jar, metadata(jar));
    }

    static JarResources forJar(
            NamespaceRemapper names,
            Set<String> nativeResources,
            ZipFile jar,
            Map<String, Object> metadata)
            throws IOException {
        return new JarResources(names, nativeResources, declarations(jar, metadata), metadata);
    }

    public String destination(String path) {
        if (path.startsWith("META-INF/services/")) {
            return "META-INF/services/"
                    + names.mapText(path.substring("META-INF/services/".length()));
        }
        if (path.startsWith("assets/vanillin/")) return null;
        // Shared engine resources come from CrankShaft; unique addon resources keep their
        // identifier namespace.
        if (path.startsWith("assets/flywheel/") && nativeResources.contains(path)) return null;
        return path;
    }

    public byte[] rewrite(String path, byte[] bytes) {
        return addons.handles(path) ? addons.rewrite(path, bytes) : resources.rewrite(path, bytes);
    }

    static Map<String, Object> metadata(ZipFile jar) throws IOException {
        return readObject(jar, "fabric.mod.json");
    }

    private static Map<String, ResourceMigration.Kind> declarations(
            ZipFile jar, Map<String, Object> metadata) throws IOException {
        Map<String, ResourceMigration.Kind> declarations = new LinkedHashMap<>();
        for (Object entry : (List<?>) metadata.getOrDefault("mixins", List.of())) {
            String config =
                    entry instanceof String string
                            ? string
                            : (String) ResourceMigration.object(entry).get("config");
            declare(jar, declarations, config, ResourceMigration.Kind.MIXIN);
            Object refmap = readObject(jar, config).get("refmap");
            if (refmap != null && jar.getEntry((String) refmap) != null)
                declare(jar, declarations, (String) refmap, ResourceMigration.Kind.REFMAP);
        }
        for (String key : List.of("accessWidener", "classTweaker")) {
            Object tweaker = metadata.get(key);
            if (tweaker != null)
                declare(jar, declarations, (String) tweaker, ResourceMigration.Kind.TWEAKER);
        }
        return declarations;
    }

    private static Map<String, Object> readObject(ZipFile jar, String path) throws IOException {
        try (var stream = jar.getInputStream(jar.getEntry(path))) {
            return ResourceMigration.object(
                    MetadataJson.read(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    private static void declare(
            ZipFile jar,
            Map<String, ResourceMigration.Kind> declarations,
            String path,
            ResourceMigration.Kind kind) {
        if (jar.getEntry(path) == null)
            throw new IllegalArgumentException(
                    "Missing declared " + kind + " resource: " + jar.getName() + "!" + path);
        var previous = declarations.putIfAbsent(path, kind);
        if (previous != null && previous != kind)
            throw new IllegalArgumentException("Conflicting metadata resource formats: " + path);
    }
}
