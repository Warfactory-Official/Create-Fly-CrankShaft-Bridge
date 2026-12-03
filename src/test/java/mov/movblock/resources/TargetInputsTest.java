package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import mov.movblock.bytecode.ClassIndex;
import mov.movblock.bytecode.NamespaceRemapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class TargetInputsTest {
    @Test
    void indexesDeclaredNestedNativeApisAndTheirTransitiveModules(@TempDir Path directory)
            throws Exception {
        String owner = NamespaceRemapper.NATIVE + "api/NestedContract";
        ClassWriter api = new ClassWriter(0);
        api.visit(Opcodes.V25, Opcodes.ACC_PUBLIC, owner, null, "java/lang/Object", null);
        api.visitField(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "FLAG",
                        "I",
                        null,
                        1)
                .visitEnd();
        api.visitEnd();
        byte[] leaf =
                jar(Map.of(owner + ".class", api.toByteArray(), "fabric.mod.json", text("{}")));
        byte[] middle =
                jar(
                        Map.of(
                                "fabric.mod.json",
                                text("{\"jars\":[{\"file\":\"api.jar\"}]}"),
                                "api.jar",
                                leaf));
        Path root =
                Files.write(
                        directory.resolve("target.jar"),
                        jar(
                                Map.of(
                                        "fabric.mod.json",
                                        text("{\"jars\":[{\"file\":\"module.jar\"}]}"),
                                        "module.jar",
                                        middle)));
        ClassIndex classes = new ClassIndex();
        try (var input = new JarInput(root)) {
            TargetInputs.read(classes, input);
        }
        assertEquals(1, classes.classes().size());
        assertEquals(true, classes.findField(owner, "FLAG", "I") != null);
        ClassNode consumer = new ClassNode();
        consumer.version = Opcodes.V25;
        consumer.access = Opcodes.ACC_PUBLIC;
        consumer.name = "fixture/NestedConsumer";
        consumer.superName = "java/lang/Object";
        MethodNode getter =
                new MethodNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "getter",
                        "()Ljava/lang/invoke/MethodHandle;",
                        null,
                        null);
        getter.instructions.add(
                new LdcInsnNode(new Handle(Opcodes.H_GETSTATIC, owner, "FLAG", "I", false)));
        getter.instructions.add(new InsnNode(Opcodes.ARETURN));
        consumer.methods.add(getter);
        ClassWriter output = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        consumer.accept(output);
        assertDoesNotThrow(
                () ->
                        JarMigration.validateReferences(
                                Map.of(consumer.name, output.toByteArray()), classes));
    }

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] jar(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream jar = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                jar.putNextEntry(new ZipEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
