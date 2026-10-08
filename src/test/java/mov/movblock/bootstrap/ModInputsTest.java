package mov.movblock.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mov.movblock.bytecode.NamespaceRemapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class ModInputsTest {
    @TempDir Path directory;

    @Test
    void includesIndirectSubclassesAndInterfacesWithoutNamespaceReferences() throws Exception {
        Path parent =
                binaryJar(
                        Map.of("fixture/ScalarFixture.class", classBytes("fixture/ScalarFixture")));
        Path child =
                binaryJar(
                        Map.of(
                                "fixture/ScalarSubclass.class",
                                classBytes("fixture/ScalarSubclass")));
        ClassWriter grandchild = new ClassWriter(0);
        grandchild.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/Grandchild",
                null,
                "fixture/ScalarSubclass",
                null);
        grandchild.visitEnd();
        Path indirect = binaryJar(Map.of("fixture/Grandchild.class", grandchild.toByteArray()));
        ClassWriter implementation = new ClassWriter(0);
        implementation.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/Implementation",
                null,
                "java/lang/Object",
                new String[] {"fixture/SourceInterface"});
        implementation.visitEnd();
        ClassWriter contract = new ClassWriter(0);
        contract.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                "fixture/SourceInterface",
                null,
                "java/lang/Object",
                new String[] {NamespaceRemapper.EMBEDDED + "api/TestContract"});
        contract.visitEnd();
        Path interfaceJar =
                binaryJar(Map.of("fixture/SourceInterface.class", contract.toByteArray()));
        Path implementingJar =
                binaryJar(Map.of("fixture/Implementation.class", implementation.toByteArray()));
        Path unrelated = jar(Map.of("fabric.mod.json", "{}"));
        ClassWriter unchanged = new ClassWriter(0);
        unchanged.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/Unchanged",
                null,
                "java/lang/Object",
                null);
        unchanged.visitEnd();
        ClassWriter outside = new ClassWriter(0);
        outside.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/Outside",
                null,
                "fixture/Unchanged",
                null);
        outside.visitEnd();
        Path unchangedJar = binaryJar(Map.of("fixture/Unchanged.class", unchanged.toByteArray()));
        Path outsideJar = binaryJar(Map.of("fixture/Outside.class", outside.toByteArray()));
        assertFalse(ModInputs.requiresMigration(child));
        assertFalse(ModInputs.requiresMigration(indirect));
        assertEquals(
                List.of(parent, interfaceJar, unchangedJar, child, implementingJar, indirect),
                ModInputs.closeConsumers(
                        List.of(
                                indirect,
                                child,
                                implementingJar,
                                parent,
                                interfaceJar,
                                unrelated,
                                unchangedJar,
                                outsideJar),
                        List.of(parent, interfaceJar, unchangedJar)));
    }

    private byte[] classBytes(String name) throws Exception {
        try (var stream = getClass().getResourceAsStream('/' + name + ".class")) {
            return stream.readAllBytes();
        }
    }

    @Test
    void discoversConsumersInDeclaredResourcesWithUnconventionalNames() throws Exception {
        String type = NamespaceRemapper.EMBEDDED + "lib/instance/TransformedInstance";
        for (Map<String, String> entries :
                List.of(
                        Map.of(
                                "fabric.mod.json",
                                "{\"accessWidener\":\"access.rules\"}",
                                "access.rules",
                                "accessWidener v2 named\naccessible class " + type),
                        Map.of(
                                "fabric.mod.json",
                                "{\"mixins\":[\"renderer.cfg\"]}",
                                "renderer.cfg",
                                "{\"plugin\":\"" + type.replace('/', '.') + "\"}"),
                        Map.of(
                                "fabric.mod.json",
                                "{\"mixins\":[\"renderer.cfg\"]}",
                                "renderer.cfg",
                                "{\"refmap\":\"mapping.data\"}",
                                "mapping.data",
                                "{\"owner\":\"L" + type + ";\"}"),
                        Map.of(
                                "fabric.mod.json",
                                "{}",
                                "META-INF/services/fixture.Service",
                                type.replace('/', '.') + "\n"))) {
            assertTrue(ModInputs.requiresMigration(jar(entries)));
        }
        assertFalse(
                ModInputs.requiresMigration(
                        jar(Map.of("fabric.mod.json", "{}", "unrelated.rules", type))));
    }

    private Path jar(Map<String, String> entries) throws Exception {
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        entries.forEach((name, value) -> bytes.put(name, value.getBytes(StandardCharsets.UTF_8)));
        return binaryJar(bytes);
    }

    private Path binaryJar(Map<String, byte[]> entries) throws Exception {
        Path path = Files.createTempFile(directory, "mod-", ".jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            zip.write(
                    entries.getOrDefault("fabric.mod.json", "{}".getBytes(StandardCharsets.UTF_8)));
            zip.closeEntry();
            for (var entry : entries.entrySet()) {
                if (entry.getKey().equals("fabric.mod.json")) continue;
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return path;
    }
}
