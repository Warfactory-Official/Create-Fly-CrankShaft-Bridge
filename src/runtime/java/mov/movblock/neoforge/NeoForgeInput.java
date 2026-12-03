package mov.movblock.neoforge;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.toml.TomlFormat;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.resources.MetadataJson;
import mov.movblock.resources.MigrationInput;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.jarcontents.JarResource;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class NeoForgeInput implements MigrationInput {
    static final String TOML = "META-INF/neoforge.mods.toml";
    static final String JARJAR = "META-INF/jarjar/metadata.json";
    static final String COMPATIBILITY_MIXINS = "create_crankshaft_bridge.adapted.mixins.json";
    final JarContents original;
    final Map<String, JarResource> resources = new LinkedHashMap<>();
    final Map<String, byte[]> overrides = new LinkedHashMap<>();
    final Map<String, String> exported = new LinkedHashMap<>();
    final Config config;
    final boolean create;
    private final AdaptedNames normalizer;
    private Set<String> entries;

    NeoForgeInput(JarContents original, Config config, boolean create) throws IOException {
        this.original = original;
        this.config = config;
        this.create = create;
        normalizer = AdaptedNames.INSTANCE;
        index(original, false);
        if (create) installCompatibilityMixins();
        rewriteDependencies();
        overrides.put(
                TOML,
                TomlFormat.instance()
                        .createWriter()
                        .writeToString(config)
                        .getBytes(StandardCharsets.UTF_8));
        indexEntries();
    }

    private void indexEntries() {
        Set<String> indexed = new LinkedHashSet<>(resources.keySet());
        indexed.addAll(overrides.keySet());
        entries = Collections.unmodifiableSet(indexed);
        exported.clear();
        for (String name : entries()) {
            String destination = AdaptedNames.exported(name);
            if (destination != null) {
                String previous = exported.putIfAbsent(destination, name);
                if (previous != null)
                    throw new IllegalArgumentException(
                            "Duplicate migrated resource: " + destination);
            }
        }
    }

    private void index(JarContents contents, boolean embedded) {
        contents.visitContent(
                (name, resource) -> {
                    if (embedded && !name.endsWith(".class") && !name.startsWith("assets/")) return;
                    // This event belongs to the retired renderer's reload pipeline; retained
                    // libraries
                    // and Create do not use it. Any remaining consumer fails native-linkage
                    // validation.
                    if (embedded
                            && normalizer
                                    .map(name)
                                    .equals(
                                            NamespaceRemapper.EMBEDDED
                                                    + "api/event/EndClientResourceReloadEvent.class"))
                        return;
                    String normalized =
                            name.endsWith(".class")
                                    ? normalizer.map(name)
                                    : AdaptedNames.resource(name);
                    if (resources.putIfAbsent(normalized, resource.retain()) != null)
                        throw new IllegalArgumentException(
                                "Duplicate Adapted input: " + normalized);
                });
    }

    void attachEngine(JarContents engine) {
        index(engine, true);
        indexEntries();
    }

    private void installCompatibilityMixins() {
        overrides.put(
                COMPATIBILITY_MIXINS,
                MetadataJson.write(
                                Map.of(
                                        "required",
                                        true,
                                        "minVersion",
                                        "0.8",
                                        "compatibilityLevel",
                                        "JAVA_25",
                                        "package",
                                        NamespaceRemapper.EMBEDDED.replace('/', '.') + "impl.mixin",
                                        "client",
                                        List.of("ModelPartAccessor", "PoseStackMixin")))
                        .getBytes(StandardCharsets.UTF_8));
    }

    private void rewriteDependencies() {
        Config dependencies = config.getOrElse("dependencies", Config.inMemory());
        int replaced = 0;
        for (Object value : dependencies.valueMap().values()) {
            for (Config dependency : (List<Config>) value) {
                if (!usesRenderer(dependency)) continue;
                dependency.set("modId", "crankshaft");
                dependency.set("versionRange", "[1.5.9,)");
                dependency.set("side", "CLIENT");
                replaced++;
            }
        }
        if (create && replaced != 1)
            throw new IllegalArgumentException(
                    "Expected one Create Flywheel dependency, found " + replaced);
        for (Config mixin : config.<List<Config>>getOrElse("mixins", List.of())) {
            List<String> required = mixin.getOrElse("requiredMods", List.of());
            if (required.contains("flywheel") || required.contains("create_flywheel"))
                mixin.set(
                        "requiredMods",
                        required.stream()
                                .map(
                                        id ->
                                                id.equals("flywheel")
                                                                || id.equals("create_flywheel")
                                                        ? "crankshaft"
                                                        : id)
                                .toList());
        }
    }

    private static boolean usesRenderer(Config dependency) {
        String id = dependency.get("modId");
        String type = dependency.getOrElse("type", "required");
        return (id.equals("flywheel") || id.equals("create_flywheel"))
                && (type.equalsIgnoreCase("required") || type.equalsIgnoreCase("optional"));
    }

    static Config parse(JarContents contents) throws IOException {
        return TomlFormat.instance()
                .createParser()
                .parse(
                        new StringReader(
                                new String(contents.readFile(TOML), StandardCharsets.UTF_8)));
    }

    @Override
    public Path path() {
        return original.getPrimaryPath();
    }

    @Override
    public Set<String> entries() {
        return entries;
    }

    @Override
    public boolean adapted() {
        return create;
    }

    @Override
    public byte[] read(String name) throws IOException {
        byte[] replacement = overrides.get(name);
        if (replacement != null) return replacement;
        byte[] bytes = resources.get(name).readAllBytes();
        if (name.endsWith(".class")) return normalizer.normalize(bytes);
        return rewriteResource(name, bytes);
    }

    @Override
    public byte[] rewriteResource(String name, byte[] bytes) {
        if (name.endsWith(".json")
                || name.endsWith(".cfg")
                || name.endsWith(".glsl")
                || name.endsWith(".vert")
                || name.endsWith(".frag"))
            return normalizer
                    .text(new String(bytes, StandardCharsets.UTF_8))
                    .getBytes(StandardCharsets.UTF_8);
        return bytes;
    }

    @Override
    public Map<String, Object> metadata() {
        List<Config> mods = config.get("mods");
        List<Config> mixins = config.getOrElse("mixins", List.of());
        List<String> mixinPaths =
                new ArrayList<>(mixins.stream().map(mixin -> mixin.<String>get("config")).toList());
        if (create) mixinPaths.add(COMPATIBILITY_MIXINS);
        return Map.of(
                "id",
                mods.getFirst().<String>get("modId"),
                "mixins",
                mixinPaths,
                "accessTransformers",
                accessTransformers());
    }

    List<String> accessTransformers() {
        List<Config> transformers = config.getOrElse("accessTransformers", List.of());
        List<String> paths =
                transformers.stream().map(transformer -> transformer.<String>get("file")).toList();
        if (paths.isEmpty() && resources.containsKey("META-INF/accesstransformer.cfg"))
            return List.of("META-INF/accesstransformer.cfg");
        return paths;
    }

    @Override
    public InputStream open(String name) throws IOException {
        if (overrides.containsKey(name)
                || name.endsWith(".class")
                || name.endsWith(".json")
                || name.endsWith(".cfg")
                || name.endsWith(".glsl")
                || name.endsWith(".vert")
                || name.endsWith(".frag")) return MigrationInput.super.open(name);
        return resources.get(name).open();
    }

    @Override
    public void close() {}
}
