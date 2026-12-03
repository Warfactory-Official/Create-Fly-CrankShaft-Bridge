package mov.movblock.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mov.movblock.resources.DemandMigration;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.game.GameProvider;
import net.fabricmc.loader.impl.game.patch.GameTransformer;
import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweaker;
import net.fabricmc.loader.impl.lib.classtweaker.api.ClassTweakerReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

class ClassTransformationTest {
    private static final String EMBEDDED = "com/zurrtum/create/client/flywheel/";
    private static final String NATIVE = "dev/engine_room/flywheel/";
    @TempDir Path directory;

    @Test
    @EnabledIfSystemProperty(named = "bridge.createJar", matches = ".+")
    void transformsThroughKnotBeforeClassTweaksAndKeepsOriginalResources() throws Exception {
        Path create = Path.of(System.getProperty("bridge.createJar")).toAbsolutePath().normalize();
        Path target =
                Path.of(
                        Class.forName("dev.engine_room.flywheel.api.instance.Instance")
                                .getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI());
        Path addon =
                jar(
                        "addon.jar",
                        Map.of(
                                "fabric.mod.json",
                                bytes("{}"),
                                "fixture/UseEngine.class",
                                classLiteral(
                                        "fixture/UseEngine",
                                        EMBEDDED + "api/instance/Instance",
                                        false),
                                EMBEDDED + "lib/Helper.class",
                                classLiteral(
                                        EMBEDDED + "lib/Helper",
                                        EMBEDDED + "api/instance/Instance",
                                        true),
                                "probe.txt",
                                bytes("original resource")));
        var tweakerField = GameTransformerInstaller.field(FabricLoaderImpl.class, "classTweaker");
        Object previousTweaker = tweakerField.get(FabricLoaderImpl.INSTANCE);
        var providerField = GameTransformerInstaller.field(FabricLoaderImpl.class, "provider");
        Object previousProvider = providerField.get(FabricLoaderImpl.INSTANCE);
        var gameDirField = GameTransformerInstaller.field(FabricLoaderImpl.class, "gameDir");
        var configDirField = GameTransformerInstaller.field(FabricLoaderImpl.class, "configDir");
        Object previousGameDir = gameDirField.get(FabricLoaderImpl.INSTANCE);
        Object previousConfigDir = configDirField.get(FabricLoaderImpl.INSTANCE);
        try (var migration = new DemandMigration(List.of(create, addon), create, target, true)) {
            ClassTweaker tweaker = ClassTweaker.newInstance();
            ClassTweakerReader.create(tweaker)
                    .read(
                            bytes("classTweaker v1 named\naccessible class fixture/UseEngine\n"),
                            "named");
            var transformer =
                    new FabricClassTransformer(
                            new GameTransformer() {
                                @Override
                                public byte[] transform(String name) {
                                    return null;
                                }
                            },
                            migration,
                            tweaker,
                            GameTransformerInstaller.setter(tweakerField),
                            new MixinRefmaps(migration, Set::of));
            ClassLoader knot = knot(transformer, true, create, addon, target);
            try {
                Class<?> consumer = knot.loadClass("fixture.UseEngine");
                assertTrue(Modifier.isPublic(consumer.getModifiers()));
                Class<?> nativeType = (Class<?>) consumer.getMethod("type").invoke(null);
                assertEquals(
                        NATIVE.replace('/', '.') + "api.instance.Instance", nativeType.getName());
                assertEquals(
                        addon,
                        Path.of(
                                consumer.getProtectionDomain()
                                        .getCodeSource()
                                        .getLocation()
                                        .toURI()));
                Class<?> helper = knot.loadClass((EMBEDDED + "lib/Helper").replace('/', '.'));
                assertEquals(nativeType, helper.getMethod("type").invoke(null));
                assertEquals(
                        addon,
                        Path.of(
                                helper.getProtectionDomain()
                                        .getCodeSource()
                                        .getLocation()
                                        .toURI()));
                try (var stream = knot.getResourceAsStream("probe.txt")) {
                    assertEquals(
                            "original resource",
                            new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                }
            } finally {
                ((URLClassLoader) knot.getParent()).close();
                closeJarCache(create, addon, target);
            }
        } finally {
            tweakerField.set(FabricLoaderImpl.INSTANCE, previousTweaker);
            providerField.set(FabricLoaderImpl.INSTANCE, previousProvider);
            gameDirField.set(FabricLoaderImpl.INSTANCE, previousGameDir);
            configDirField.set(FabricLoaderImpl.INSTANCE, previousConfigDir);
        }
    }

    @Test
    void rejectsAnAffectedClassDefinedDuringThePreTransformerInterval() throws Exception {
        Path create = jar("create.jar", Map.of("fabric.mod.json", bytes("{}")));
        Path target = jar("target.jar", Map.of("fabric.mod.json", bytes("{}")));
        Path addon =
                jar(
                        "addon.jar",
                        Map.of(
                                "fabric.mod.json",
                                bytes("{}"),
                                "fixture/Preloaded.class",
                                classLiteral("fixture/Preloaded", EMBEDDED + "api/Probe", true)));
        ClassLoader knot = knot(null, false, create, addon);
        try (var migration = new DemandMigration(List.of(create, addon), create, target, true)) {
            var loaded = knot.getClass().getDeclaredMethod("findLoadedClassFwd", String.class);
            loaded.setAccessible(true);
            migration.trackDefinedClasses(
                    name -> {
                        try {
                            return loaded.invoke(knot, name) != null;
                        } catch (ReflectiveOperationException failure) {
                            throw new AssertionError(failure);
                        }
                    });
            knot.loadClass("fixture.Preloaded");
            var failure = assertThrows(IllegalStateException.class, migration::beginTransforming);
            assertTrue(failure.getMessage().contains("fixture/Preloaded"));
        } finally {
            ((URLClassLoader) knot.getParent()).close();
            closeJarCache(create, addon);
        }
    }

    private static void closeJarCache(Path... paths) throws Exception {
        for (Path path : paths) {
            var connection =
                    (JarURLConnection)
                            URI.create("jar:" + path.toUri() + "!/").toURL().openConnection();
            connection.getJarFile().close();
        }
    }

    private ClassLoader knot(GameTransformer transformer, boolean enabled, Path... inputs)
            throws Exception {
        GameProvider provider =
                (GameProvider)
                        Proxy.newProxyInstance(
                                getClass().getClassLoader(),
                                new Class<?>[] {GameProvider.class},
                                (_, method, _) -> {
                                    if (method.getName().equals("getEntrypointTransformer"))
                                        return transformer;
                                    if (method.getName().equals("getLaunchDirectory"))
                                        return directory;
                                    if (method.getName().equals("getBuiltinTransforms"))
                                        return Set.of(GameProvider.BuiltinTransform.CLASS_TWEAKS);
                                    throw new AssertionError(method);
                                });
        if (enabled) FabricLoaderImpl.INSTANCE.setGameProvider(provider);
        Class<?> type = Class.forName("net.fabricmc.loader.impl.launch.knot.KnotClassLoader");
        var constructor =
                type.getDeclaredConstructor(boolean.class, EnvType.class, GameProvider.class);
        constructor.setAccessible(true);
        ClassLoader loader = (ClassLoader) constructor.newInstance(false, EnvType.CLIENT, provider);
        Object delegate = GameTransformerInstaller.field(type, "delegate").get(loader);
        var add = delegate.getClass().getDeclaredMethod("addCodeSource", Path.class);
        add.setAccessible(true);
        for (Path path : inputs) add.invoke(delegate, path);
        if (enabled) {
            Object mixin =
                    Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[] {IMixinTransformer.class},
                            (_, method, arguments) -> {
                                if (method.getName().equals("transformClassBytes"))
                                    return arguments[2];
                                throw new AssertionError(method);
                            });
            GameTransformerInstaller.field(delegate.getClass(), "mixinTransformer")
                    .set(delegate, mixin);
            GameTransformerInstaller.field(delegate.getClass(), "transformInitialized")
                    .set(delegate, true);
        }
        return loader;
    }

    private static byte[] classLiteral(String name, String referenced, boolean publicClass) {
        var writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V25,
                publicClass ? Opcodes.ACC_PUBLIC : 0,
                name,
                null,
                "java/lang/Object",
                null);
        var method =
                writer.visitMethod(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        "type",
                        "()Ljava/lang/Class;",
                        null,
                        null);
        method.visitCode();
        method.visitLdcInsn(Type.getObjectType(referenced));
        method.visitInsn(Opcodes.ARETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private Path jar(String name, Map<String, byte[]> entries) throws Exception {
        Path path = directory.resolve(name).toAbsolutePath().normalize();
        try (var jar = new ZipOutputStream(Files.newOutputStream(path))) {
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
