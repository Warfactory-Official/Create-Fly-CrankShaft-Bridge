package mov.movblock.cli;

import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.EngineTakeover;
import mov.movblock.bytecode.MigrationPreparation;
import mov.movblock.bytecode.NamespaceRemapper;
import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.TargetInputs;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Compares production artifact emission with the source compiler without parent fallback. */
public final class MinifiedCorpusMain {
    public static void main(String[] args) throws Exception {
        Path artifact = Path.of(args[0]);
        Symbols symbols = new Symbols(Path.of(args[1]));
        Path target = Path.of(args[2]);
        Path create = Path.of(args[3]).toAbsolutePath().normalize();
        List<Path> inputs = new ArrayList<>(List.of(create));
        for (int index = 4; index < args.length; index++)
            inputs.add(Path.of(args[index]).toAbsolutePath().normalize());
        ClassIndex original = new ClassIndex();
        for (Path input : inputs) original.read(input);
        ClassIndex nativeClasses = new ClassIndex();
        TargetInputs.read(nativeClasses, target);
        var names =
                NamespaceRemapper.forMigration(
                        new MigrationPreparation().prepare(original), nativeClasses);
        try (var loader = new ArtifactLoader(artifact.toUri().toURL())) {
            String migrationName = "mov.movblock.resources.DemandMigration";
            Class<?> migrationType = loader.loadClass(symbols.type(migrationName));
            var constructor =
                    migrationType.getDeclaredConstructor(List.class, Path.class, Path.class);
            constructor.setAccessible(true);
            var sourcesField =
                    migrationType.getDeclaredField(
                            symbols.member(migrationName, "java.util.Map sources"));
            sourcesField.setAccessible(true);
            String sourceName = migrationName + "$Source";
            var open =
                    loader.loadClass(symbols.type(sourceName))
                            .getDeclaredMethod(
                                    symbols.member(
                                            sourceName,
                                            "java.io.InputStream open(java.lang.String)"),
                                    String.class);
            open.setAccessible(true);
            try (var expected = new DemandMigration(inputs, create, target);
                    AutoCloseable actual =
                            (AutoCloseable) constructor.newInstance(inputs, create, target)) {
                Map<?, ?> sources = (Map<?, ?>) sourcesField.get(actual);
                int compared = 0;
                for (Path input : inputs) {
                    try (ZipFile jar = new ZipFile(input.toFile())) {
                        for (String entry : jar.stream().map(ZipEntry::getName).sorted().toList()) {
                            if (!entry.endsWith(".class") || entry.startsWith("META-INF/versions/"))
                                continue;
                            String name = entry.substring(0, entry.length() - 6);
                            if (EngineTakeover.retired(name) || names.externalDefinition(name))
                                continue;
                            String requested = names.map(name) + ".class";
                            try (InputStream source = expected.source(input).open(requested);
                                    InputStream transformed =
                                            (InputStream)
                                                    open.invoke(sources.get(input), requested)) {
                                byte[] sourceBytes = source.readAllBytes();
                                byte[] artifactBytes = transformed.readAllBytes();
                                if (!Arrays.equals(sourceBytes, artifactBytes)
                                        && !Arrays.equals(
                                                canonical(
                                                        sourceBytes,
                                                        original.classes().get(name),
                                                        names),
                                                canonical(
                                                        artifactBytes,
                                                        original.classes().get(name),
                                                        names))) {
                                    Path report = Path.of("build/reports/minified-corpus");
                                    Files.createDirectories(report);
                                    Files.write(report.resolve("source.class"), sourceBytes);
                                    Files.write(report.resolve("artifact.class"), artifactBytes);
                                    throw new IllegalStateException(
                                            "Artifact emission differs: " + name);
                                }
                            }
                            compared++;
                        }
                    }
                }
                System.out.println("MINIFIED_CORPUS_PASSED equivalent_classes=" + compared);
            }
        }
    }

    private static byte[] canonical(byte[] bytes, ClassNode original, NamespaceRemapper names) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        Map<String, Integer> originalLocals = new HashMap<>();
        Map<String, Integer> originalNames = new HashMap<>();
        for (var method : original.methods) {
            originalLocals.put(method.name + names.mapMethodDesc(method.desc), method.maxLocals);
            originalNames.merge(method.name, method.maxLocals, Math::max);
        }
        for (var method : node.methods) {
            int arguments = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
            for (Type argument : Type.getArgumentTypes(method.desc))
                arguments += argument.getSize();
            int protectedSlots =
                    originalLocals.getOrDefault(
                            method.name + method.desc,
                            originalNames.getOrDefault(method.name, arguments));
            Map<Integer, Integer> slots = new HashMap<>();
            int next = protectedSlots;
            // Preserve original locals; identity-map traversal can reorder added scratch slots.
            for (var instruction : method.instructions) {
                if (instruction instanceof VarInsnNode variable && variable.var >= protectedSlots) {
                    Integer mapped = slots.get(variable.var);
                    if (mapped == null) {
                        mapped = next;
                        int opcode = variable.getOpcode();
                        next +=
                                opcode == Opcodes.LLOAD
                                                || opcode == Opcodes.DLOAD
                                                || opcode == Opcodes.LSTORE
                                                || opcode == Opcodes.DSTORE
                                        ? 2
                                        : 1;
                        slots.put(variable.var, mapped);
                    }
                    variable.var = mapped;
                } else if (instruction instanceof IincInsnNode increment
                        && increment.var >= protectedSlots) {
                    Integer mapped = slots.get(increment.var);
                    if (mapped == null) {
                        mapped = next++;
                        slots.put(increment.var, mapped);
                    }
                    increment.var = mapped;
                }
            }
            method.maxLocals = Math.max(protectedSlots, next);
        }
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static final class ArtifactLoader extends URLClassLoader {
        private ArtifactLoader(URL artifact) {
            super(new URL[] {artifact}, MinifiedCorpusMain.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("mov.movblock.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) loaded = findClass(name);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }

    private static final class Symbols {
        private final Map<String, String> types = new HashMap<>();
        private final Map<String, Map<String, String>> members = new HashMap<>();

        private Symbols(Path mapping) throws Exception {
            String owner = null;
            for (String line : Files.readAllLines(mapping)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] halves = line.trim().split(" -> ", 2);
                if (!line.startsWith(" ")) {
                    owner = halves[0];
                    types.put(owner, halves[1].substring(0, halves[1].length() - 1));
                    members.put(owner, new HashMap<>());
                } else {
                    String signature =
                            halves[0]
                                    .replaceFirst("^\\d+:\\d+:", "")
                                    .replaceFirst(":\\d+(?::\\d+)?$", "");
                    members.get(owner).putIfAbsent(signature, halves[1]);
                }
            }
        }

        private String type(String original) {
            return types.get(original);
        }

        private String member(String owner, String signature) {
            return members.get(owner).get(signature);
        }
    }
}
