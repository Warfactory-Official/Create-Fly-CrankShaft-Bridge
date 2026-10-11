package mov.movblock.neoforge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import net.neoforged.fml.jarcontents.JarContents;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class NativeNamespaceTest {
    @TempDir Path directory;

    @Test
    void preservesNativeSymbolsAndUnrelatedRendererConflicts() throws Exception {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V25,
                Opcodes.ACC_PUBLIC,
                "fixture/NativeIntegration",
                null,
                "java/lang/Object",
                null);
        writer.visitField(
                        Opcodes.ACC_PUBLIC,
                        "type",
                        "Ldev/engine_room/flywheel/api/instance/InstanceType;",
                        null,
                        null)
                .visitEnd();
        writer.visitEnd();
        byte[] original = writer.toByteArray();
        Path path = directory.resolve("optional-integration.jar");
        try (var jar = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var entry :
                    Map.of(
                                    "META-INF/neoforge.mods.toml",
                                    "[[mods]]\nmodId='fixture'\nversion='1'\n[[dependencies.fixture]]\nmodId='flywheel'\ntype='incompatible'\nversionRange='[1.0,)'\n"
                                            .getBytes(StandardCharsets.UTF_8),
                                    "fixture/NativeIntegration.class",
                                    original)
                            .entrySet()) {
                jar.putNextEntry(new ZipEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        try (JarContents contents = JarContents.ofPath(path);
                NeoForgeInput input =
                        new NeoForgeInput(contents, NeoForgeInput.parse(contents), false)) {
            assertArrayEquals(original, input.read("fixture/NativeIntegration.class"));
            com.electronwill.nightconfig.core.Config dependencies =
                    input.config.get("dependencies");
            java.util.List<com.electronwill.nightconfig.core.Config> conflicts =
                    dependencies.get("fixture");
            assertEquals("flywheel", conflicts.getFirst().get("modId"));
        }
    }
}
