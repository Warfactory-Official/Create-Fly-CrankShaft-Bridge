package mov.movblock.bootstrap;

import mov.movblock.resources.DemandMigration;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Knot's resource loader is replaced before class tweakers or Mixin read mod bytes. */
public final class KnotClasspathInstaller {
    public void install(ClassLoader knot, DemandMigration migration) throws Exception {
        if (!knot.getClass()
                .getName()
                .equals("net.fabricmc.loader.impl.launch.knot.KnotClassLoader"))
            throw new IllegalStateException(
                    "Unsupported Fabric class loader: " + knot.getClass().getName());
        Object delegate = field(knot.getClass(), "delegate").get(knot);
        if ((Boolean) field(delegate.getClass(), "transformInitialized").get(delegate))
            throw new IllegalStateException(
                    "Migration must be installed before transformer initialization");
        URLClassLoader urls = (URLClassLoader) field(knot.getClass(), "urlLoader").get(knot);
        if (urls != knot.getParent())
            throw new IllegalStateException("Knot resource loader is not its parent");
        var defined = knot.getClass().getDeclaredMethod("findLoadedClassFwd", String.class);
        defined.setAccessible(true);
        migration.trackDefinedClasses(
                name -> {
                    try {
                        return defined.invoke(knot, name) != null;
                    } catch (ReflectiveOperationException exception) {
                        throw new IllegalStateException(
                                "Cannot check defined mod class: " + name, exception);
                    }
                });
        var sources = migration.sources();
        Set<Path> seen = new HashSet<>();
        URL[] next = new URL[urls.getURLs().length];
        URL[] previous = urls.getURLs();
        for (int index = 0; index < next.length; index++) {
            URL url = previous[index];
            if (url.getProtocol().equals("file")) {
                Path path = Path.of(url.toURI()).toAbsolutePath().normalize();
                var source = sources.get(path);
                if (source != null) {
                    seen.add(path);
                    url = MigrationUrls.root(source);
                }
            }
            next[index] = url;
        }
        if (!seen.equals(sources.keySet()))
            throw new IllegalStateException("Not every mod is present on Knot's classpath");
        replacePath(urls, next);
        ((Map<?, ?>) field(delegate.getClass(), "metadataCache").get(delegate)).clear();
    }

    private static void replacePath(URLClassLoader urls, URL[] next) throws Exception {
        var constructor = urls.getClass().getDeclaredConstructor(URL[].class);
        constructor.setAccessible(true);
        URLClassLoader replacement = (URLClassLoader) constructor.newInstance((Object) next);
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        long offset = unsafe.objectFieldOffset(URLClassLoader.class.getDeclaredField("ucp"));
        Object retired = unsafe.getObject(urls, offset);
        unsafe.putObjectVolatile(urls, offset, unsafe.getObject(replacement, offset));
        unsafe.putObjectVolatile(replacement, offset, retired);
        replacement.close();
    }

    static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
