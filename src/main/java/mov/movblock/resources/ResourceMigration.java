package mov.movblock.resources;

import mov.movblock.bytecode.EngineTakeover;
import mov.movblock.bytecode.NamespaceRemapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

public final class ResourceMigration {
    enum Kind {
        MIXIN,
        REFMAP,
        TWEAKER,
        TRANSFORMER
    }

    public static final String SHADERS = "assets/flywheel/flywheel/";
    private static final String GLOWING_VERTEX_SHADER =
            "assets/create/shaders/core/glowing_shader.vsh";
    private static final Pattern LIGHT_INPUT = Pattern.compile("(?m)^in ivec2 UV2;\\r?$");
    private final NamespaceRemapper names;
    private final Set<String> nativeResources;
    private final Map<String, Kind> declarations;
    private final AddonResources addons;

    ResourceMigration(
            NamespaceRemapper names, Set<String> nativeResources, Map<String, Kind> declarations) {
        this(names, nativeResources, declarations, new AddonResources(Map.of()));
    }

    private ResourceMigration(
            NamespaceRemapper names,
            Set<String> nativeResources,
            Map<String, Kind> declarations,
            AddonResources addons) {
        this.names = names;
        this.nativeResources = Set.copyOf(nativeResources);
        this.declarations = Map.copyOf(declarations);
        this.addons = addons;
    }

    static ResourceMigration forJar(
            NamespaceRemapper names, Set<String> nativeResources, ZipFile jar) throws IOException {
        return new ResourceMigration(
                names,
                nativeResources,
                declarations(jar),
                new AddonResources(readObject(jar, "fabric.mod.json")));
    }

    public static Set<String> metadataResources(ZipFile jar) throws IOException {
        return Set.copyOf(declarations(jar).keySet());
    }

    private static Map<String, Kind> declarations(ZipFile jar) throws IOException {
        Map<String, Kind> declarations = new LinkedHashMap<>();
        Map<String, Object> metadata = readObject(jar, "fabric.mod.json");
        for (Object entry : (List<?>) metadata.getOrDefault("mixins", List.of())) {
            String config =
                    entry instanceof String string ? string : (String) object(entry).get("config");
            declare(jar, declarations, config, Kind.MIXIN);
            Object refmap = readObject(jar, config).get("refmap");
            if (refmap != null && jar.getEntry((String) refmap) != null)
                declare(jar, declarations, (String) refmap, Kind.REFMAP);
        }
        for (String key : List.of("accessWidener", "classTweaker")) {
            Object tweaker = metadata.get(key);
            if (tweaker != null) declare(jar, declarations, (String) tweaker, Kind.TWEAKER);
        }
        return declarations;
    }

    private static Map<String, Object> readObject(ZipFile jar, String path) throws IOException {
        try (var stream = jar.getInputStream(jar.getEntry(path))) {
            return object(
                    MetadataJson.read(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    private static void declare(
            ZipFile jar, Map<String, Kind> declarations, String path, Kind kind) {
        if (jar.getEntry(path) == null) {
            throw new IllegalArgumentException(
                    "Missing declared " + kind + " resource: " + jar.getName() + "!" + path);
        }
        Kind previous = declarations.putIfAbsent(path, kind);
        if (previous != null && previous != kind) {
            throw new IllegalArgumentException("Conflicting metadata resource formats: " + path);
        }
    }

    public String destination(String path) {
        if (path.startsWith("META-INF/services/")) {
            return "META-INF/services/"
                    + names.mapText(path.substring("META-INF/services/".length()));
        }
        if (path.startsWith("assets/vanillin/")) {
            return null;
        }
        // Shared engine resources come from CrankShaft; unique addon resources keep their
        // identifier namespace.
        if (path.startsWith("assets/flywheel/") && nativeResources.contains(path)) {
            return null;
        }
        return path;
    }

    public byte[] rewrite(String path, byte[] bytes) {
        if (addons.handles(path)) return addons.rewrite(path, bytes);
        if (path.equals(GLOWING_VERTEX_SHADER)) {
            String source = new String(bytes, StandardCharsets.UTF_8);
            var lightInput = LIGHT_INPUT.matcher(source);
            if (!lightInput.find() || source.contains("in ivec2 UV1;")) {
                throw new IllegalArgumentException(
                        "Unexpected glowing shader vertex inputs: " + path);
            }
            // ENTITY includes UV1 before UV2; Vulkan's rebinder compacts locations for missing
            // inputs.
            return lightInput
                    .replaceFirst("in ivec2 UV1;\nin ivec2 UV2;")
                    .getBytes(StandardCharsets.UTF_8);
        }
        Kind kind = declarations.get(path);
        if (!path.equals("fabric.mod.json")
                && kind == null
                && !path.startsWith("META-INF/services/")) {
            return bytes;
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (path.equals("fabric.mod.json")) {
            Map<String, Object> metadata = object(MetadataJson.read(text));
            metadata.computeIfPresent("entrypoints", (_, value) -> mapStrings(value));
            metadata.computeIfPresent("languageAdapters", (_, value) -> mapStrings(value));
            return MetadataJson.write(metadata).getBytes(StandardCharsets.UTF_8);
        }
        if (kind == Kind.MIXIN || kind == Kind.REFMAP) {
            Map<String, Object> metadata = object(MetadataJson.read(text));
            if (kind == Kind.MIXIN) {
                String prefix = (String) metadata.getOrDefault("package", "");
                metadata.put(
                        "package",
                        names.mapPackageName(prefix.replace('.', '/')).replace('/', '.'));
                for (String section : List.of("mixins", "client", "server")) {
                    Object value = metadata.get(section);
                    if (value instanceof List<?> mixins) {
                        metadata.put(
                                section,
                                mixins.stream()
                                        .filter(
                                                it ->
                                                        !EngineTakeover.retiredMixin(
                                                                prefix + '.' + it))
                                        .toList());
                    }
                }
            }
            return MetadataJson.write(mapStrings(metadata)).getBytes(StandardCharsets.UTF_8);
        }
        if (kind == Kind.TWEAKER || kind == Kind.TRANSFORMER) {
            StringBuilder output = new StringBuilder();
            for (String line : text.split("\\R", -1)) {
                String[] tokens = line.strip().split("\\s+");
                boolean retired =
                        Arrays.stream(tokens)
                                .map(token -> token.replace('.', '/'))
                                .anyMatch(EngineTakeover::retired);
                if (retired) {
                    continue;
                }
                for (int i = 0; i < tokens.length; i++) {
                    tokens[i] = names.mapText(tokens[i]);
                }
                output.append(String.join(" ", tokens)).append('\n');
            }
            return output.toString().getBytes(StandardCharsets.UTF_8);
        }
        if (path.startsWith("META-INF/services/")) {
            StringBuilder output = new StringBuilder();
            for (String line : text.split("\\R", -1)) {
                int comment = line.indexOf('#');
                String provider = (comment < 0 ? line : line.substring(0, comment)).strip();
                output.append(names.mapText(provider));
                if (comment >= 0) {
                    output.append(' ').append(line.substring(comment));
                }
                output.append('\n');
            }
            return output.toString().getBytes(StandardCharsets.UTF_8);
        }
        return bytes;
    }

    private Object mapStrings(Object value) {
        if (value instanceof String string) {
            return names.mapText(string);
        }
        if (value instanceof List<?> list) {
            return list.stream().map(this::mapStrings).toList();
        }
        if (value instanceof Map<?, ?> object) {
            Map<String, Object> result = new LinkedHashMap<>();
            object.forEach(
                    (key, child) -> result.put(names.mapText((String) key), mapStrings(child)));
            return result;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object value) {
        return (Map<String, Object>) value;
    }
}
