package mov.movblock.bootstrap;

import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

/** Knot's resource loader is replaced before class tweakers or Mixin read mod bytes. */
public final class KnotClasspathInstaller {
    @SuppressWarnings("unchecked")
    public void install(ClassLoader knot, Map<Path, Path> replacements) throws Exception {
        if (!knot.getClass()
                .getName()
                .equals("net.fabricmc.loader.impl.launch.knot.KnotClassLoader")) {
            throw new IllegalStateException(
                    "Unsupported Fabric class loader: " + knot.getClass().getName());
        }
        Object delegate = field(knot.getClass(), "delegate").get(knot);
        if ((Boolean) field(delegate.getClass(), "transformInitialized").get(delegate)) {
            throw new IllegalStateException(
                    "Migration must be installed before transformer initialization");
        }
        URLClassLoader urls = (URLClassLoader) field(knot.getClass(), "urlLoader").get(knot);
        if (urls != knot.getParent()) {
            throw new IllegalStateException("Knot resource loader is not its parent");
        }
        var loaded = delegate.getClass().getDeclaredMethod("isClassLoaded", String.class);
        loaded.setAccessible(true);
        for (Path original : replacements.keySet()) {
            try (ZipFile jar = new ZipFile(original.toFile())) {
                for (var entry :
                        jar.stream()
                                .filter(
                                        it ->
                                                it.getName().endsWith(".class")
                                                        && !it.getName()
                                                                .startsWith("META-INF/versions/"))
                                .toList()) {
                    String name =
                            entry.getName()
                                    .substring(0, entry.getName().length() - 6)
                                    .replace('/', '.');
                    if ((Boolean) loaded.invoke(delegate, name)) {
                        throw new IllegalStateException(
                                "Mod class loaded before migration: " + name);
                    }
                }
            }
        }
        Set<Path> seen = new HashSet<>();
        URL[] next =
                Arrays.stream(urls.getURLs())
                        .map(
                                url -> {
                                    try {
                                        if (!url.getProtocol().equals("file")) {
                                            return url;
                                        }
                                        Path path =
                                                Path.of(url.toURI()).toAbsolutePath().normalize();
                                        Path replacement = replacements.get(path);
                                        if (replacement == null) {
                                            return url;
                                        }
                                        seen.add(path);
                                        return replacement.toUri().toURL();
                                    } catch (Exception exception) {
                                        throw new IllegalArgumentException(
                                                "Invalid Knot code source URL: " + url, exception);
                                    }
                                })
                        .toArray(URL[]::new);
        if (!seen.equals(replacements.keySet())) {
            throw new IllegalStateException(
                    "Not every migrated mod is present on Knot's classpath");
        }
        var constructor = urls.getClass().getDeclaredConstructor(URL[].class);
        constructor.setAccessible(true);
        URLClassLoader replacementLoader = (URLClassLoader) constructor.newInstance((Object) next);
        Field codeSources = field(delegate.getClass(), "codeSources");
        Set<Path> sources = new HashSet<>((Set<Path>) codeSources.get(delegate));
        for (var entry : replacements.entrySet()) {
            if (!sources.remove(entry.getKey())) {
                throw new IllegalStateException("Missing Knot code source: " + entry.getKey());
            }
            sources.add(entry.getValue());
        }
        Field prefixes = field(delegate.getClass(), "allowedPrefixes");
        Map<Path, String[]> allowed = (Map<Path, String[]>) prefixes.get(delegate);
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        // Preserve loader identity and parent delegation; changing only Knot.urlLoader would leave
        // an old resource graph.
        Field ucp = URLClassLoader.class.getDeclaredField("ucp");
        long offset = unsafe.objectFieldOffset(ucp);
        Object retiredPath = unsafe.getObject(urls, offset);
        Object path = unsafe.getObject(replacementLoader, offset);
        unsafe.putObjectVolatile(urls, offset, path);
        unsafe.putObjectVolatile(replacementLoader, offset, retiredPath);
        replacementLoader.close();
        codeSources.set(delegate, Set.copyOf(sources));
        for (var entry : replacements.entrySet()) {
            String[] restrictions = allowed.remove(entry.getKey());
            if (restrictions != null) {
                allowed.put(entry.getValue(), restrictions);
            }
        }
        ((Map<?, ?>) field(delegate.getClass(), "metadataCache").get(delegate)).clear();
    }

    static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
