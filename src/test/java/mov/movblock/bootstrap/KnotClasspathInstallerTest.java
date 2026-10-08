package mov.movblock.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.fabricmc.api.EnvType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;

import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class KnotClasspathInstallerTest {
    @TempDir Path directory;

    @Test
    void installsBeforeTransformersAndChangesBothKnotAndParentResources() throws Exception {
        Path original = jar("original.jar", "original");
        Path replacement = jar("replacement.jar", "replacement");
        ClassLoader knot = knot(original);
        ClassLoader parent = knot.getParent();
        try {
            new KnotClasspathInstaller().install(knot, Map.of(original, replacement));
            assertSame(parent, knot.getParent());
            try (var stream = knot.getResourceAsStream("probe.txt")) {
                assertEquals(
                        "replacement", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            try (var stream = parent.getResourceAsStream("probe.txt")) {
                assertEquals(
                        "replacement", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            Class<?> probe = knot.loadClass("fixture.LoaderProbe");
            assertSame(knot, probe.getClassLoader());
            assertEquals("replacement", probe.getMethod("value").invoke(null));
        } finally {
            close(knot, original, replacement);
        }
    }

    @Test
    void rejectsAlreadyDefinedModClasses() throws Exception {
        Path original = jar("original.jar", "original");
        Path replacement = jar("replacement.jar", "replacement");
        ClassLoader knot = knot(original);
        try {
            assertEquals(
                    "original",
                    knot.loadClass("fixture.LoaderProbe").getMethod("value").invoke(null));
            var failure =
                    assertThrows(
                            Exception.class,
                            () ->
                                    new KnotClasspathInstaller()
                                            .install(knot, Map.of(original, replacement)));
            assertTrue(failure.getMessage().contains("loaded before migration"));
        } finally {
            close(knot, original, replacement);
        }
    }

    private ClassLoader knot(Path input) throws Exception {
        Class<?> type = Class.forName("net.fabricmc.loader.impl.launch.knot.KnotClassLoader");
        Class<?> provider = Class.forName("net.fabricmc.loader.impl.game.GameProvider");
        var constructor = type.getDeclaredConstructor(boolean.class, EnvType.class, provider);
        constructor.setAccessible(true);
        ClassLoader loader = (ClassLoader) constructor.newInstance(false, EnvType.CLIENT, null);
        Object delegate = KnotClasspathInstaller.field(type, "delegate").get(loader);
        var add = delegate.getClass().getDeclaredMethod("addCodeSource", Path.class);
        add.setAccessible(true);
        add.invoke(delegate, input);
        return loader;
    }

    private Path jar(String name, String value) throws Exception {
        byte[] bytes;
        try (var stream = getClass().getResourceAsStream("/fixture/LoaderProbe.class")) {
            bytes = stream.readAllBytes();
        }
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        for (var method : node.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof LdcInsnNode literal && literal.cst.equals("original")) {
                    literal.cst = value;
                }
            }
        }
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        Path path = directory.resolve(name).toAbsolutePath();
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(path))) {
            output.putNextEntry(new ZipEntry("fixture/LoaderProbe.class"));
            output.write(writer.toByteArray());
            output.closeEntry();
            output.putNextEntry(new ZipEntry("probe.txt"));
            output.write(value.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        return path;
    }

    private static void close(ClassLoader knot, Path... jars) throws Exception {
        ((URLClassLoader) knot.getParent()).close();
        for (Path path : jars) {
            var connection =
                    (JarURLConnection) new URL("jar:" + path.toUri() + "!/").openConnection();
            connection.getJarFile().close();
        }
    }
}
