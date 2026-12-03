package mov.movblock.build;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

/** Enforces the compiled dependency boundaries of the production and standalone artifacts. */
public final class ArtifactBoundary {
    private ArtifactBoundary() {}

    public static void main(String[] arguments) throws Exception {
        Map<String, byte[]> production = archive(Path.of(arguments[0]));
        Map<String, byte[]> offline = archive(Path.of(arguments[1]));
        Set<String> commonClasses = directoryClasses(arguments[2]);
        Set<String> runtimeClasses = directoryClasses(arguments[3]);
        Set<String> offlineClasses = directoryClasses(arguments[4]);
        Set<String> expected = new HashSet<>(commonClasses);
        expected.addAll(runtimeClasses);
        if (!production.keySet().equals(expected)) {
            Set<String> extra = new TreeSet<>(production.keySet());
            extra.removeAll(expected);
            Set<String> missing = new TreeSet<>(expected);
            missing.removeAll(production.keySet());
            throw new IllegalStateException(
                    "Production class set differs: extra=" + extra + ", missing=" + missing);
        }
        Map<String, Set<String>> graph = new HashMap<>();
        production.forEach(
                (name, bytes) -> {
                    Set<String> references = references(bytes);
                    for (String reference : references) {
                        if (offlineClasses.contains(reference))
                            throw new IllegalStateException(
                                    name + " links to offline class " + reference);
                    }
                    graph.put(name, references);
                });
        Set<String> roots = declaredRoots(Path.of(arguments[0]), production.keySet());
        roots.add("mov/movblock/runtime/PrimitiveTransforms");
        roots.add("mov/movblock/runtime/BorrowedArguments");
        Set<String> reachable = new HashSet<>();
        var pending = new ArrayDeque<>(roots);
        while (!pending.isEmpty()) {
            String name = pending.removeFirst();
            if (!reachable.add(name)) continue;
            for (String reference : graph.get(name)) {
                if (production.containsKey(reference)) pending.addLast(reference);
            }
        }
        Set<String> unused = new TreeSet<>(expected);
        unused.removeAll(reachable);
        if (!unused.isEmpty())
            throw new IllegalStateException(
                    "Production classes unused by declared runtime entrypoints: " + unused);
        offline.forEach(
                (name, bytes) -> {
                    if (runtimeClasses.contains(name) || gameClass(name))
                        throw new IllegalStateException(
                                "Runtime class in offline artifact: " + name);
                    for (String reference : references(bytes)) {
                        if (runtimeClasses.contains(reference) || gameClass(reference))
                            throw new IllegalStateException(
                                    name + " links to game/loader class " + reference);
                    }
                });
        System.out.println(
                "Production: "
                        + commonClasses.size()
                        + " common + "
                        + runtimeClasses.size()
                        + " runtime classes; all reachable from declared entrypoints and support roots, zero offline links");
        System.out.println(
                "Offline: " + offlineClasses.size() + " source classes; zero game/loader links");
    }

    private static Set<String> declaredRoots(Path path, Set<String> classes) throws Exception {
        Set<String> roots = new HashSet<>();
        Set<String> mixins = new HashSet<>();
        try (var jar = new JarFile(path.toFile())) {
            try (var input = jar.getInputStream(jar.getJarEntry("fabric.mod.json"))) {
                var metadata =
                        JsonParser.parseString(
                                        new String(input.readAllBytes(), StandardCharsets.UTF_8))
                                .getAsJsonObject();
                metadata.getAsJsonObject("languageAdapters")
                        .asMap()
                        .values()
                        .forEach(value -> roots.add(value.getAsString().replace('.', '/')));
                for (JsonElement value : metadata.getAsJsonArray("mixins")) {
                    mixins.add(
                            value.isJsonPrimitive()
                                    ? value.getAsString()
                                    : value.getAsJsonObject().get("config").getAsString());
                }
            }
            String manifestMixins = jar.getManifest().getMainAttributes().getValue("MixinConfigs");
            mixins.addAll(List.of(manifestMixins.split(",")));
            for (String name : mixins) {
                try (var input = jar.getInputStream(jar.getJarEntry(name))) {
                    var config =
                            JsonParser.parseString(
                                            new String(
                                                    input.readAllBytes(), StandardCharsets.UTF_8))
                                    .getAsJsonObject();
                    String prefix = config.get("package").getAsString().replace('.', '/') + '/';
                    for (String side : List.of("mixins", "client", "server")) {
                        if (!config.has(side)) continue;
                        for (JsonElement value : config.getAsJsonArray(side)) {
                            String type = prefix + value.getAsString().replace('.', '/');
                            if (classes.contains(type)) roots.add(type);
                        }
                    }
                }
            }
            for (var service :
                    jar.stream()
                            .filter(
                                    entry ->
                                            !entry.isDirectory()
                                                    && entry.getName()
                                                            .startsWith("META-INF/services/"))
                            .toList()) {
                try (var input = jar.getInputStream(service)) {
                    for (String line :
                            new String(input.readAllBytes(), StandardCharsets.UTF_8)
                                    .lines()
                                    .toList()) {
                        String provider = line.split("#", 2)[0].strip();
                        if (!provider.isEmpty()) roots.add(provider.replace('.', '/'));
                    }
                }
            }
        }
        return roots;
    }

    private static boolean gameClass(String name) {
        return name.startsWith("net/fabricmc/")
                || name.startsWith("net/neoforged/")
                || name.startsWith("net/minecraft/")
                || name.startsWith("org/spongepowered/");
    }

    private static Set<String> references(byte[] bytes) {
        Set<String> references = new HashSet<>();
        new ClassReader(bytes)
                .accept(
                        new ClassRemapper(
                                new ClassVisitor(Opcodes.ASM9) {
                                    @Override
                                    public MethodVisitor visitMethod(
                                            int access,
                                            String name,
                                            String descriptor,
                                            String signature,
                                            String[] exceptions) {
                                        return new MethodVisitor(Opcodes.ASM9) {};
                                    }
                                },
                                new Remapper(Opcodes.ASM9) {
                                    @Override
                                    public String map(String name) {
                                        references.add(name);
                                        return name;
                                    }
                                }),
                        0);
        return references;
    }

    private static Set<String> directoryClasses(String roots) throws Exception {
        Set<String> classes = new TreeSet<>();
        for (String value : roots.split(Pattern.quote(File.pathSeparator))) {
            Path root = Path.of(value);
            try (var files = Files.walk(root)) {
                for (Path file :
                        files.filter(path -> path.toString().endsWith(".class")).toList()) {
                    classes.add(new ClassReader(Files.readAllBytes(file)).getClassName());
                }
            }
        }
        return classes;
    }

    private static Map<String, byte[]> archive(Path path) throws Exception {
        Map<String, byte[]> classes = new HashMap<>();
        try (var archive = new JarFile(path.toFile())) {
            for (var entry :
                    archive.stream().filter(value -> value.getName().endsWith(".class")).toList()) {
                try (var input = archive.getInputStream(entry)) {
                    byte[] bytes = input.readAllBytes();
                    classes.put(new ClassReader(bytes).getClassName(), bytes);
                }
            }
        }
        return classes;
    }
}
