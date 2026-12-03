package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

class NativeInputsTest {
    @Test
    void retainsTheIndexAfterReleasingTheSingleReader() throws Exception {
        var writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V25, Opcodes.ACC_PUBLIC, "fixture/Native", null, "java/lang/Object", null);
        writer.visitEnd();
        var archive =
                new Input(
                        Map.of(
                                "fixture/Native.class",
                                writer.toByteArray(),
                                "fabric.mod.json",
                                "{}".getBytes(StandardCharsets.UTF_8)));
        try (var nativeInputs = new NativeInputs(archive)) {
            assertTrue(nativeInputs.entries().contains("fixture/Native.class"));
            assertTrue(nativeInputs.classes().classes().containsKey("fixture/Native"));
            assertTrue(archive.closed);
            assertTrue(nativeInputs.classes().classes().containsKey("fixture/Native"));
            assertEquals(2, archive.reads);
        }
    }

    @Test
    void releasesTheReaderWhenIndexingFailsOrIsNeverRequested() throws Exception {
        var malformed = new Input(Map.of("fabric.mod.json", "{".getBytes(StandardCharsets.UTF_8)));
        try (var nativeInputs = new NativeInputs(malformed)) {
            assertThrows(IllegalArgumentException.class, nativeInputs::classes);
            assertTrue(malformed.closed);
        }
        var unused = new Input(Map.of());
        try (var nativeInputs = new NativeInputs(unused)) {
            assertTrue(nativeInputs.entries().isEmpty());
        }
        assertTrue(unused.closed);
        assertEquals(0, unused.reads);
    }

    private static final class Input implements ArchiveInput {
        private final Map<String, byte[]> files;
        private int reads;
        private boolean closed;

        private Input(Map<String, byte[]> files) {
            this.files = files;
        }

        @Override
        public Path path() {
            return Path.of("native.jar");
        }

        @Override
        public Set<String> entries() {
            return files.keySet();
        }

        @Override
        public byte[] read(String name) throws IOException {
            if (closed) throw new IOException("Reader is closed");
            reads++;
            return files.get(name);
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
