package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mov.movblock.bytecode.NamespaceRemapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class DemandMigrationTest {
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void preservesConstructionFailureAndClosesEvenUnregisteredInputs(boolean failDuringIndexing)
            throws Exception {
        int[] closed = {0};
        IllegalArgumentException original = new IllegalArgumentException("original failure");
        class Input implements MigrationInput {
            private final boolean first;

            Input(boolean first) {
                this.first = first;
            }

            @Override
            public Path path() {
                return directory.resolve(first ? "first.jar" : "second.jar");
            }

            @Override
            public java.util.Set<String> entries() {
                if (first && failDuringIndexing) throw original;
                return java.util.Set.of();
            }

            @Override
            public byte[] read(String name) {
                throw new AssertionError("No class or resource should be demanded");
            }

            @Override
            public Map<String, Object> metadata() {
                if (first) throw original;
                return Map.of();
            }

            @Override
            public void close() throws IOException {
                closed[0]++;
                throw new IOException("close failure");
            }
        }
        Input first = new Input(true);
        Input second = new Input(false);
        Path target = jar("target.jar", Map.of());
        var failure =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new DemandMigration(List.of(first, second), first.path(), target));
        assertEquals(original, failure);
        assertEquals(2, closed[0]);
        assertEquals(2, failure.getSuppressed().length);
    }

    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void migratesClientLifecycleBeforeMixinPreparation() throws Exception {
        Path create = Path.of(System.getProperty("bridge.createJar")).toAbsolutePath().normalize();
        Path target =
                Path.of(
                        Class.forName("dev.engine_room.flywheel.impl.task.TaskExecutorImpl")
                                .getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI());
        try (var migration = new DemandMigration(List.of(create), create, target);
                var stream =
                        migration
                                .sources()
                                .get(create)
                                .open("com/zurrtum/create/client/mixin/MinecraftMixin.class")) {
            ClassNode node = new ClassNode();
            new ClassReader(stream.readAllBytes()).accept(node, 0);
            assertTrue(node.methods.stream().anyMatch(method -> method.name.equals("endReload")));
            assertTrue(node.methods.stream().noneMatch(method -> method.name.equals("onStopping")));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void logsEmissionLinkageFailureBeforeResourceLoadersCanHideIt() throws Exception {
        Path create = Path.of(System.getProperty("bridge.createJar")).toAbsolutePath().normalize();
        Path target =
                Path.of(
                        Class.forName("dev.engine_room.flywheel.impl.task.TaskExecutorImpl")
                                .getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI());
        String executor = NamespaceRemapper.EMBEDDED + "impl/task/TaskExecutorImpl";
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/InvalidLinkage",
                null,
                "java/lang/Object",
                null);
        var method =
                writer.visitMethod(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "run",
                        "(L" + executor + ";)V",
                        null,
                        null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitMethodInsn(
                Opcodes.INVOKEINTERFACE, executor, "missingNativeMethod", "()V", true);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(1, 1);
        method.visitEnd();
        writer.visitEnd();
        Path addon =
                jar(
                        "invalid-linkage.jar",
                        Map.of(
                                "fabric.mod.json", bytes("{}"),
                                "fixture/InvalidLinkage.class", writer.toByteArray()));
        List<LogRecord> records = new ArrayList<>();
        Handler handler =
                new Handler() {
                    @Override
                    public void publish(LogRecord record) {
                        records.add(record);
                    }

                    @Override
                    public void flush() {}

                    @Override
                    public void close() {}
                };
        Logger logger = Logger.getLogger(DemandMigration.class.getName());
        logger.addHandler(handler);
        try (var migration = new DemandMigration(List.of(create, addon), create, target)) {
            var failure =
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    migration
                                            .sources()
                                            .get(addon)
                                            .open("fixture/InvalidLinkage.class"));
            assertTrue(failure.getMessage().contains("missingNativeMethod"));
            assertTrue(
                    records.stream()
                            .anyMatch(
                                    record ->
                                            record.getThrown() == failure
                                                    && record.getMessage()
                                                            .contains("fixture/InvalidLinkage")
                                                    && record.getMessage()
                                                            .contains(addon.toString())));
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void migratesInheritedAccessOnDemandAndDoesNotEmitUnusedUnsupportedClasses() throws Exception {
        Path create = Path.of(System.getProperty("bridge.createJar")).toAbsolutePath().normalize();
        Path target =
                Path.of(
                        Class.forName("dev.engine_room.flywheel.lib.instance.AbstractInstance")
                                .getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI());
        String base = "com/zurrtum/create/client/content/kinetics/base/RotatingInstance";
        ClassWriter child = new ClassWriter(0);
        child.visit(Opcodes.V25, Opcodes.ACC_PUBLIC, "fixture/DemandChild", null, base, null);
        var method = child.visitMethod(Opcodes.ACC_PUBLIC, "axis", "(B)V", null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitVarInsn(Opcodes.ILOAD, 1);
        method.visitFieldInsn(Opcodes.PUTFIELD, "fixture/DemandChild", "rotationAxisX", "B");
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(2, 2);
        method.visitEnd();
        child.visitEnd();
        ClassWriter unused = new ClassWriter(0);
        unused.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/Unsupported",
                null,
                "java/lang/Object",
                null);
        unused.visitField(
                        Opcodes.ACC_PUBLIC,
                        "backend",
                        "L" + NamespaceRemapper.EMBEDDED + "backend/Unsupported;",
                        null,
                        null)
                .visitEnd();
        unused.visitEnd();
        Path addon =
                jar(
                        "addon.jar",
                        Map.of(
                                "fabric.mod.json",
                                bytes("{}"),
                                "fixture/DemandChild.class",
                                child.toByteArray(),
                                "fixture/Unsupported.class",
                                unused.toByteArray()));
        try (var migration = new DemandMigration(List.of(create, addon), create, target)) {
            try (var stream =
                    migration
                            .sources()
                            .get(create)
                            .open(
                                    "com/zurrtum/create/client/catnip/render/SpriteShiftEntry.class")) {
                ClassNode sprite = new ClassNode();
                new ClassReader(stream.readAllBytes()).accept(sprite, 0);
                assertTrue(
                        sprite.methods.stream()
                                .anyMatch(
                                        candidate ->
                                                candidate.name.equals(
                                                        "createBridge$stableSprites")));
            }
            assertTrue(migration.affectedDefinition("fixture/DemandChild"));
            var source = migration.sources().get(addon);
            byte[] compiled;
            try (var stream = source.open("fixture/DemandChild.class")) {
                compiled = stream.readAllBytes();
            }
            ClassNode node = new ClassNode();
            new ClassReader(compiled).accept(node, 0);
            var axis = node.methods.getFirst();
            assertTrue(
                    java.util.Arrays.stream(axis.instructions.toArray())
                            .noneMatch(
                                    instruction ->
                                            instruction instanceof FieldInsnNode field
                                                    && field.name.equals("rotationAxisX")));
            assertTrue(
                    java.util.Arrays.stream(axis.instructions.toArray())
                            .anyMatch(
                                    instruction ->
                                            instruction instanceof MethodInsnNode call
                                                    && call.name.equals("slabPtr")));
            try (var stream = source.open("fixture/DemandChild.class")) {
                assertArrayEquals(compiled, stream.readAllBytes());
            }
            assertThrows(
                    IllegalArgumentException.class, () -> source.open("fixture/Unsupported.class"));
        }
    }

    @Test
    void leavesAnUnrelatedRefmapWithEngineStringsUntouched() throws Exception {
        Path create = jar("create.jar", Map.of("fabric.mod.json", bytes("{}")));
        Path target = jar("target.jar", Map.of("fabric.mod.json", bytes("{}")));
        byte[] refmap = bytes("{\"owner\":\"" + NamespaceRemapper.EMBEDDED + "lib/Unused\"}");
        Path unrelated =
                jar(
                        "unrelated.jar",
                        Map.of(
                                "fabric.mod.json",
                                bytes("{\"mixins\":[\"ambient.json\"]}"),
                                "ambient.json",
                                bytes("{\"refmap\":\"mapping.data\"}"),
                                "mapping.data",
                                refmap));
        try (var migration = new DemandMigration(List.of(create, unrelated), create, target);
                var stream = migration.sources().get(unrelated).open("mapping.data")) {
            assertArrayEquals(refmap, stream.readAllBytes());
        }
    }

    private Path jar(String name, Map<String, byte[]> entries) throws Exception {
        Path path = directory.resolve(name).toAbsolutePath().normalize();
        try (ZipOutputStream jar = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var entry : entries.entrySet()) {
                jar.putNextEntry(new ZipEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        return path;
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
