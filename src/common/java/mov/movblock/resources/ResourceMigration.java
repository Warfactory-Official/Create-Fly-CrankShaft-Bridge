package mov.movblock.resources;

import mov.movblock.bytecode.EngineTakeover;
import mov.movblock.bytecode.NamespaceRemapper;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class ResourceMigration {
    enum Kind {
        MIXIN,
        REFMAP,
        TWEAKER,
        TRANSFORMER
    }

    static final String GLOWING_VERTEX_SHADER = "assets/create/shaders/core/glowing_shader.vsh";
    private static final Pattern LIGHT_INPUT = Pattern.compile("(?m)^in ivec2 UV2;\\r?$");
    private static final Pattern EXPLICIT_LIGHT_INPUT =
            Pattern.compile(
                    "(?m)^layout\\(location = 3\\) in ivec2 UV2;\\r?\\n"
                            + "layout\\(location = 4\\) in vec3 Normal;\\r?$");
    private final NamespaceRemapper names;
    private final Map<String, Kind> declarations;

    ResourceMigration(NamespaceRemapper names, Map<String, Kind> declarations) {
        this.names = names;
        this.declarations = Map.copyOf(declarations);
    }

    public byte[] rewrite(String path, byte[] bytes) {
        if (path.equals(GLOWING_VERTEX_SHADER)) {
            return rewriteGlowingShader(bytes);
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

    static byte[] rewriteGlowingShader(byte[] bytes) {
        String source = new String(bytes, StandardCharsets.UTF_8);
        var lightInput = EXPLICIT_LIGHT_INPUT.matcher(source);
        boolean explicit = lightInput.find();
        if (!explicit) lightInput = LIGHT_INPUT.matcher(source);
        if (source.contains("in ivec2 UV1;") || !explicit && !lightInput.find()) {
            throw new IllegalArgumentException(
                    "Unexpected glowing shader vertex inputs: " + GLOWING_VERTEX_SHADER);
        }
        // ENTITY includes UV1 before UV2; explicit input locations must shift Normal with it.
        return lightInput
                .replaceFirst(
                        explicit
                                ? "layout(location = 3) in ivec2 UV1;\n"
                                        + "layout(location = 4) in ivec2 UV2;\n"
                                        + "layout(location = 5) in vec3 Normal;"
                                : "in ivec2 UV1;\nin ivec2 UV2;")
                .getBytes(StandardCharsets.UTF_8);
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
