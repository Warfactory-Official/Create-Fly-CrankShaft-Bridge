package mov.movblock.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mov.movblock.resources.DemandMigration;
import mov.movblock.resources.MigrationFileSystem;
import net.fabricmc.api.EnvType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class DemandLoaderTest {
    @TempDir Path directory;

    @Test
    void rejectsAnAffectedClassDefinedBeforeInstallation() throws Exception {
        Path create = jar("create.jar", Map.of("fabric.mod.json", bytes("{}")));
        Path target = jar("target.jar", Map.of("fabric.mod.json", bytes("{}")));
        var writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(
                org.objectweb.asm.Opcodes.V25,
                org.objectweb.asm.Opcodes.ACC_PUBLIC,
                "fixture/Preloaded",
                null,
                "java/lang/Object",
                null);
        writer.visitField(
                        org.objectweb.asm.Opcodes.ACC_PUBLIC,
                        "engine",
                        "Lcom/zurrtum/create/client/flywheel/lib/Unused;",
                        null,
                        null)
                .visitEnd();
        writer.visitEnd();
        Path addon =
                jar(
                        "addon.jar",
                        Map.of(
                                "fabric.mod.json",
                                bytes("{}"),
                                "fixture/Preloaded.class",
                                writer.toByteArray()));
        ClassLoader knot = knot(create, addon);
        try (var migration = new DemandMigration(List.of(create, addon), create, target)) {
            knot.loadClass("fixture.Preloaded");
            new KnotClasspathInstaller().install(knot, migration);
            var failure =
                    assertThrows(
                            IllegalStateException.class,
                            () -> migration.sources().get(addon).open("fixture/Preloaded.class"));
            assertTrue(failure.getCause().getMessage().contains("loaded before migration"));
        } finally {
            ((URLClassLoader) knot.getParent()).close();
            for (Path path : List.of(create, addon)) {
                var connection =
                        (java.net.JarURLConnection)
                                java.net
                                        .URI
                                        .create("jar:" + path.toUri() + "!/")
                                        .toURL()
                                        .openConnection();
                connection.getJarFile().close();
            }
        }
    }

    @Test
    void untouchedModsUseOriginalBytesAndMissingRefmapsDoNotAbortTheLoader() throws Exception {
        Path create = jar("create.jar", Map.of("fabric.mod.json", bytes("{}")));
        Path target = jar("target.jar", Map.of("fabric.mod.json", bytes("{}")));
        byte[] probe;
        try (var stream = getClass().getResourceAsStream("/fixture/LoaderProbe.class")) {
            probe = stream.readAllBytes();
        }
        Path unrelated =
                jar(
                        "unrelated mod.jar",
                        Map.of(
                                "fabric.mod.json", bytes("{\"mixins\":[\"ambient.json\"]}"),
                                "ambient.json", bytes("{\"refmap\":\"missing.json\"}"),
                                "fixture/LoaderProbe.class", probe,
                                "fixture/Unused.class", new byte[] {0},
                                "probe.txt", bytes("original")));
        ClassLoader knot = knot(create, unrelated);
        try (var migration = new DemandMigration(List.of(create, unrelated), create, target)) {
            ClassLoader parent = knot.getParent();
            new KnotClasspathInstaller().install(knot, migration);
            assertSame(parent, knot.getParent());
            assertEquals(
                    "original",
                    knot.loadClass("fixture.LoaderProbe").getMethod("value").invoke(null));
            assertSame(knot, knot.loadClass("fixture.LoaderProbe").getClassLoader());
            assertEquals(
                    unrelated,
                    Path.of(
                            knot.loadClass("fixture.LoaderProbe")
                                    .getProtectionDomain()
                                    .getCodeSource()
                                    .getLocation()
                                    .toURI()));
            assertNotNull(knot.getResource("ambient.json"));
            assertEquals(null, knot.getResource("missing.json"));
            try (var stream = parent.getResourceAsStream("probe.txt")) {
                assertEquals("original", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            try (var zip = FileSystems.newFileSystem(unrelated)) {
                Path root =
                        MigrationFileSystem.root(
                                zip.getPath("/"), migration.sources().get(unrelated));
                assertEquals("original", Files.readString(root.resolve("probe.txt")));
                assertFalse(Files.exists(root.resolve("missing.json")));
                try (var paths = Files.walk(root)) {
                    assertTrue(paths.anyMatch(path -> path.toString().endsWith("ambient.json")));
                }
            }
        } finally {
            ((URLClassLoader) knot.getParent()).close();
            for (Path path : List.of(create, unrelated)) {
                var connection =
                        (java.net.JarURLConnection)
                                java.net
                                        .URI
                                        .create("jar:" + path.toUri() + "!/")
                                        .toURL()
                                        .openConnection();
                connection.getJarFile().close();
            }
        }
    }

    private ClassLoader knot(Path... inputs) throws Exception {
        Class<?> type = Class.forName("net.fabricmc.loader.impl.launch.knot.KnotClassLoader");
        Class<?> provider = Class.forName("net.fabricmc.loader.impl.game.GameProvider");
        var constructor = type.getDeclaredConstructor(boolean.class, EnvType.class, provider);
        constructor.setAccessible(true);
        ClassLoader loader = (ClassLoader) constructor.newInstance(false, EnvType.CLIENT, null);
        Object delegate = KnotClasspathInstaller.field(type, "delegate").get(loader);
        var add = delegate.getClass().getDeclaredMethod("addCodeSource", Path.class);
        add.setAccessible(true);
        for (Path path : inputs) add.invoke(delegate, path);
        return loader;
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
