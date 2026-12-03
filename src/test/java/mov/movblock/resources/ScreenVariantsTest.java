package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.ClassInputs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class ScreenVariantsTest {
    private static final String SCREEN = "net/minecraft/client/gui/screens/Screen";
    private static final String MENU = "fixture/ui/Menu";
    private static final String VARIANT = MENU + "$Bridge$ui_addon";
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void isolatesScreensAndTheirPrivateNestsInOfflineAndDemandInputs(boolean demand)
            throws Exception {
        Path host =
                jar(
                        "create.jar",
                        "create",
                        Map.of(
                                SCREEN,
                                type(SCREEN, "java/lang/Object", 0, false, false),
                                MENU,
                                type(MENU, SCREEN, 1, true, false),
                                MENU + "$Item",
                                type(MENU + "$Item", "java/lang/Object", 1, false, true)));
        Path addon =
                jar(
                        "addon.jar",
                        "ui_addon",
                        Map.of(
                                MENU,
                                type(MENU, SCREEN, 2, true, false),
                                MENU + "$Item",
                                type(MENU + "$Item", "java/lang/Object", 2, false, true),
                                "fixture/Factory",
                                factory()));
        byte[] before = Files.readAllBytes(addon);
        Map<String, byte[]> definitions = new HashMap<>();
        if (demand) {
            Path target = jar("target.jar", "target", Map.of());
            try (DemandMigration migration =
                    new DemandMigration(List.of(host, addon), host, target, false)) {
                var source = migration.source(addon);
                assertFalse(source.exists(MENU + ".class"));
                for (String name : List.of(SCREEN, MENU, MENU + "$Item"))
                    try (var stream = migration.source(host).open(name + ".class")) {
                        definitions.put(name, stream.readAllBytes());
                    }
                for (String name : List.of(VARIANT, VARIANT + "$Item", "fixture/Factory"))
                    try (var stream = source.open(name + ".class")) {
                        definitions.put(name, stream.readAllBytes());
                    }
            }
        } else {
            ClassIndex classes = new ClassIndex();
            ClassInputs.read(classes, host);
            var names = ClassInputs.read(classes, addon);
            assertEquals(VARIANT, names.get(MENU));
            classes.classes()
                    .forEach(
                            (name, node) -> {
                                ClassWriter writer = new ClassWriter(0);
                                node.accept(writer);
                                definitions.put(name, writer.toByteArray());
                            });
        }
        ClassLoader loader =
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve)
                            throws ClassNotFoundException {
                        if (!definitions.containsKey(name.replace('.', '/')))
                            return super.loadClass(name, resolve);
                        Class<?> loaded = findLoadedClass(name);
                        if (loaded == null) loaded = findClass(name);
                        if (resolve) resolveClass(loaded);
                        return loaded;
                    }

                    @Override
                    protected Class<?> findClass(String name) throws ClassNotFoundException {
                        byte[] bytes = definitions.get(name.replace('.', '/'));
                        if (bytes == null) throw new ClassNotFoundException(name);
                        return defineClass(name, bytes, 0, bytes.length);
                    }
                };
        Class<?> original = loader.loadClass(MENU.replace('/', '.'));
        assertEquals(
                1, original.getMethod("value").invoke(original.getConstructor().newInstance()));
        Class<?> factory = loader.loadClass("fixture.Factory");
        Object ownScreen = factory.getMethod("screen").invoke(null);
        assertEquals(VARIANT.replace('/', '.'), ownScreen.getClass().getName());
        assertEquals(2, factory.getMethod("item").invoke(null));
        assertArrayEquals(before, Files.readAllBytes(addon));
    }

    @Test
    void rejectsUnrelatedDuplicateClassesAndIncompleteScreenNests() throws Exception {
        Path host =
                jar(
                        "host.jar",
                        "create",
                        Map.of(
                                SCREEN,
                                type(SCREEN, "java/lang/Object", 0, false, false),
                                MENU,
                                type(MENU, SCREEN, 1, true, false),
                                MENU + "$Item",
                                type(MENU + "$Item", "java/lang/Object", 1, false, true)));
        Path incomplete =
                jar("incomplete.jar", "ui_addon", Map.of(MENU, type(MENU, SCREEN, 2, true, false)));
        ClassIndex classes = new ClassIndex();
        ClassInputs.read(classes, host);
        assertThrows(IllegalArgumentException.class, () -> ClassInputs.read(classes, incomplete));
        Path plain =
                jar(
                        "plain.jar",
                        "plain",
                        Map.of(SCREEN, type(SCREEN, "java/lang/Object", 0, false, false)));
        ClassIndex separate = new ClassIndex();
        ClassInputs.read(separate, host);
        // The vanilla Screen itself is infrastructure, not an addon screen variant.
        assertThrows(IllegalArgumentException.class, () -> ClassInputs.read(separate, plain));
    }

    private Path jar(String filename, String id, Map<String, byte[]> classes) throws Exception {
        Path path = directory.resolve(filename);
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(path))) {
            output.putNextEntry(new ZipEntry("fabric.mod.json"));
            output.write(("{\"id\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            for (var entry : classes.entrySet()) {
                output.putNextEntry(new ZipEntry(entry.getKey() + ".class"));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return path;
    }

    private static byte[] type(
            String name, String parent, int value, boolean nest, boolean member) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V25, Opcodes.ACC_PUBLIC, name, null, parent, null);
        if (nest) writer.visitNestMember(MENU + "$Item");
        if (member) writer.visitNestHost(MENU);
        writer.visitField(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "VALUE",
                        "I",
                        null,
                        value)
                .visitEnd();
        var constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, parent, "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        var getter = writer.visitMethod(Opcodes.ACC_PUBLIC, "value", "()I", null, null);
        getter.visitCode();
        getter.visitFieldInsn(Opcodes.GETSTATIC, member ? MENU : name, "VALUE", "I");
        getter.visitInsn(Opcodes.IRETURN);
        getter.visitMaxs(0, 0);
        getter.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] factory() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V25, Opcodes.ACC_PUBLIC, "fixture/Factory", null, "java/lang/Object", null);
        for (boolean item : new boolean[] {false, true}) {
            var method =
                    writer.visitMethod(
                            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                            item ? "item" : "screen",
                            item ? "()I" : "()L" + SCREEN + ";",
                            null,
                            null);
            method.visitCode();
            String created = item ? MENU + "$Item" : MENU;
            method.visitTypeInsn(Opcodes.NEW, created);
            method.visitInsn(Opcodes.DUP);
            method.visitMethodInsn(Opcodes.INVOKESPECIAL, created, "<init>", "()V", false);
            if (item) method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, created, "value", "()I", false);
            method.visitInsn(item ? Opcodes.IRETURN : Opcodes.ARETURN);
            method.visitMaxs(0, 0);
            method.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
