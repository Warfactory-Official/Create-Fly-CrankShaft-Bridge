package mov.movblock.bootstrap;

import sun.misc.Unsafe;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;

/** Replaces a URL classpath before transformation begins, retaining the owning loader. */
final class UrlClassPathSwap {
    private static final Unsafe UNSAFE;
    private static final long CLASSPATH_OFFSET;

    static {
        try {
            var singleton = Unsafe.class.getDeclaredField("theUnsafe");
            singleton.setAccessible(true);
            UNSAFE = (Unsafe) singleton.get(null);
            var classpath = URLClassLoader.class.getDeclaredField("ucp");
            if (classpath.getType().isPrimitive())
                throw new IllegalStateException("URLClassLoader.ucp must be a reference field");
            CLASSPATH_OFFSET = UNSAFE.objectFieldOffset(classpath);
        } catch (ReflectiveOperationException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private UrlClassPathSwap() {}

    static void replace(URLClassLoader loader, URL[] urls) throws IOException {
        try (var donor = new URLClassLoader(urls, loader.getParent())) {
            Object next = UNSAFE.getObject(donor, CLASSPATH_OFFSET);
            Object retired = UNSAFE.getAndSetObject(loader, CLASSPATH_OFFSET, next);
            // The donor now owns the old path; closing it leaves the published path open.
            UNSAFE.putObjectVolatile(donor, CLASSPATH_OFFSET, retired);
        }
    }
}
