package mov.movblock.resources;

import java.io.IOError;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.ClosedFileSystemException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.ProviderMismatchException;
import java.nio.file.ReadOnlyFileSystemException;
import java.nio.file.StandardOpenOption;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.spi.FileSystemProvider;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A read-only mod-root view using the same migrated streams as Knot and Mixin. */
public final class MigrationFileSystem extends FileSystem {
    public interface ResourceView {
        InputStream open(String name) throws IOException;

        boolean visible(String name);

        default long size(String name) throws IOException {
            try (InputStream stream = open(name)) {
                return stream.transferTo(OutputStream.nullOutputStream());
            }
        }

        default URI origin(Path root) {
            URI uri = root.toUri();
            if (uri.getScheme().equals("jar")) {
                String jar = uri.getRawSchemeSpecificPart();
                return URI.create(jar.substring(0, jar.indexOf("!/")));
            }
            return uri;
        }
    }

    private final FileSystem delegate;
    private final Path root;
    private final ResourceView source;
    private final Provider provider = new Provider();
    private final Map<Path, URI> uris = new HashMap<>();
    private final Set<DirectoryStream<Path>> directories = ConcurrentHashMap.newKeySet();
    private Path uriDirectory;
    private volatile boolean open = true;

    private MigrationFileSystem(Path root, ResourceView source) {
        delegate = root.getFileSystem();
        this.root = root.toAbsolutePath().normalize();
        this.source = source;
    }

    public static Path root(Path root, DemandMigration.Source source) {
        Path viewed =
                root(
                        root,
                        new ResourceView() {
                            @Override
                            public InputStream open(String name) throws IOException {
                                return source.open(name);
                            }

                            @Override
                            public boolean visible(String name) {
                                return source.visible(name);
                            }
                        });
        source.attach((MigrationFileSystem) viewed.getFileSystem());
        return viewed;
    }

    public static Path root(Path root, ResourceView source) {
        return new MigrationFileSystem(root, source).wrap(root);
    }

    private ViewPath wrap(Path path) {
        return path == null ? null : new ViewPath(path);
    }

    private Path unwrap(Path path) {
        if (!isOpen()) throw new ClosedFileSystemException();
        if (path.getFileSystem() != this) throw new ProviderMismatchException();
        return ((ViewPath) path).delegate;
    }

    private String name(Path path) {
        return root.relativize(unwrap(path).toAbsolutePath().normalize())
                .toString()
                .replace('\\', '/');
    }

    @Override
    public FileSystemProvider provider() {
        return provider;
    }

    @Override
    public synchronized void close() throws IOException {
        if (!open) return;
        open = false;
        uris.clear();
        IOException failure = null;
        for (DirectoryStream<Path> directory : directories) {
            try {
                directory.close();
            } catch (IOException closing) {
                if (failure == null) failure = closing;
                else failure.addSuppressed(closing);
            }
        }
        if (uriDirectory != null) {
            try (var paths = Files.walk(uriDirectory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    try {
                        Files.delete(path);
                    } catch (IOException deleting) {
                        if (failure == null) failure = deleting;
                        else failure.addSuppressed(deleting);
                    }
                }
            } catch (IOException walking) {
                if (failure == null) failure = walking;
                else failure.addSuppressed(walking);
            }
        }
        if (failure != null) throw failure;
    }

    @Override
    public boolean isOpen() {
        return open && delegate.isOpen();
    }

    @Override
    public boolean isReadOnly() {
        return true;
    }

    @Override
    public String getSeparator() {
        return delegate.getSeparator();
    }

    @Override
    public Iterable<Path> getRootDirectories() {
        return java.util.List.of(getPath("/"));
    }

    @Override
    public Iterable<FileStore> getFileStores() {
        return delegate.getFileStores();
    }

    @Override
    public Set<String> supportedFileAttributeViews() {
        return Set.of("basic");
    }

    @Override
    public Path getPath(String first, String... more) {
        return wrap(delegate.getPath(first, more));
    }

    @Override
    public PathMatcher getPathMatcher(String pattern) {
        PathMatcher matcher = delegate.getPathMatcher(pattern);
        return path -> matcher.matches(unwrap(path));
    }

    @Override
    public java.nio.file.attribute.UserPrincipalLookupService getUserPrincipalLookupService() {
        return delegate.getUserPrincipalLookupService();
    }

    @Override
    public WatchService newWatchService() {
        throw new UnsupportedOperationException("Migrated resource views do not support watches");
    }

    private final class ViewPath implements Path {
        private final Path delegate;

        private ViewPath(Path delegate) {
            this.delegate = delegate;
        }

        @Override
        public FileSystem getFileSystem() {
            return MigrationFileSystem.this;
        }

        @Override
        public boolean isAbsolute() {
            return delegate.isAbsolute();
        }

        @Override
        public Path getRoot() {
            return wrap(delegate.getRoot());
        }

        @Override
        public Path getFileName() {
            return wrap(delegate.getFileName());
        }

        @Override
        public Path getParent() {
            return wrap(delegate.getParent());
        }

        @Override
        public int getNameCount() {
            return delegate.getNameCount();
        }

        @Override
        public Path getName(int index) {
            return wrap(delegate.getName(index));
        }

        @Override
        public Path subpath(int begin, int end) {
            return wrap(delegate.subpath(begin, end));
        }

        @Override
        public boolean startsWith(Path other) {
            return other.getFileSystem() == getFileSystem() && delegate.startsWith(unwrap(other));
        }

        @Override
        public boolean startsWith(String other) {
            return delegate.startsWith(other);
        }

        @Override
        public boolean endsWith(Path other) {
            return other.getFileSystem() == getFileSystem() && delegate.endsWith(unwrap(other));
        }

        @Override
        public boolean endsWith(String other) {
            return delegate.endsWith(other);
        }

        @Override
        public Path normalize() {
            return wrap(delegate.normalize());
        }

        @Override
        public Path resolve(Path other) {
            return wrap(delegate.resolve(unwrap(other)));
        }

        @Override
        public Path resolve(String other) {
            return wrap(delegate.resolve(other));
        }

        @Override
        public Path relativize(Path other) {
            return wrap(delegate.relativize(unwrap(other)));
        }

        @Override
        public URI toUri() {
            return uri(this);
        }

        @Override
        public Path toAbsolutePath() {
            return wrap(delegate.toAbsolutePath());
        }

        @Override
        public Path toRealPath(LinkOption... options) throws IOException {
            provider.checkAccess(this);
            return wrap(delegate.toRealPath(options));
        }

        @Override
        public WatchKey register(
                WatchService watcher, WatchEvent.Kind<?>[] events, WatchEvent.Modifier... modifiers)
                throws IOException {
            throw new UnsupportedOperationException(
                    "Migrated resource views do not support watches");
        }

        @Override
        public Iterator<Path> iterator() {
            Iterator<Path> iterator = delegate.iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                @Override
                public Path next() {
                    return wrap(iterator.next());
                }
            };
        }

        @Override
        public int compareTo(Path other) {
            if (other.getFileSystem() != getFileSystem())
                throw new ClassCastException("Paths belong to different filesystem views");
            return delegate.compareTo(unwrap(other));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof MigrationFileSystem.ViewPath path
                    && path.getFileSystem() == getFileSystem()
                    && delegate.equals(path.delegate);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(getFileSystem()) + delegate.hashCode();
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }

    private synchronized URI uri(ViewPath path) {
        try {
            provider.checkAccess(path);
            Path absolute = unwrap(path).toAbsolutePath().normalize();
            // FML's module location identifies the enclosing mod; entry URLs expose migrated bytes.
            if (absolute.equals(root)) return source.origin(root);
            URI cached = uris.get(absolute);
            if (cached != null) return cached;
            if (uriDirectory == null)
                uriDirectory = Files.createTempDirectory("create-crankshaft-bridge-resources-");
            Path exported = uriDirectory.resolve(name(path)).normalize();
            if (!exported.startsWith(uriDirectory))
                throw new IllegalArgumentException("Resource escaped its mod root: " + path);
            if (Files.isDirectory(absolute)) {
                Files.createDirectories(exported);
            } else {
                Files.createDirectories(exported.getParent());
                try (InputStream stream = source.open(name(path))) {
                    Files.copy(stream, exported);
                } catch (IOException | RuntimeException failure) {
                    try {
                        Files.deleteIfExists(exported);
                    } catch (IOException deleting) {
                        failure.addSuppressed(deleting);
                    }
                    throw failure;
                }
            }
            URI uri = exported.toUri();
            uris.put(absolute, uri);
            return uri;
        } catch (IOException exception) {
            throw new IOError(exception);
        }
    }

    private final class Provider extends FileSystemProvider {
        @Override
        public String getScheme() {
            return "file";
        }

        @Override
        public FileSystem newFileSystem(URI uri, Map<String, ?> env) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileSystem getFileSystem(URI uri) {
            getPath(uri);
            return MigrationFileSystem.this;
        }

        @Override
        public Path getPath(URI uri) {
            if (!getScheme().equalsIgnoreCase(uri.getScheme()))
                throw new IllegalArgumentException("Unsupported URI scheme: " + uri);
            synchronized (MigrationFileSystem.this) {
                if (!isOpen()) throw new ClosedFileSystemException();
                if (uri.equals(source.origin(root))) return wrap(root);
                for (var entry : uris.entrySet()) {
                    if (uri.equals(entry.getValue())) return wrap(entry.getKey());
                }
            }
            throw new java.nio.file.FileSystemNotFoundException(uri.toString());
        }

        @Override
        public InputStream newInputStream(Path path, OpenOption... options) throws IOException {
            for (OpenOption option : options)
                if (option != StandardOpenOption.READ) throw new ReadOnlyFileSystemException();
            checkAccess(path);
            return source.open(name(path));
        }

        @Override
        public SeekableByteChannel newByteChannel(
                Path path, Set<? extends OpenOption> options, FileAttribute<?>... attrs)
                throws IOException {
            for (OpenOption option : options)
                if (option != StandardOpenOption.READ) throw new ReadOnlyFileSystemException();
            try (InputStream stream = newInputStream(path)) {
                return new Bytes(stream.readAllBytes());
            }
        }

        @Override
        public DirectoryStream<Path> newDirectoryStream(
                Path path, DirectoryStream.Filter<? super Path> filter) throws IOException {
            synchronized (MigrationFileSystem.this) {
                DirectoryStream<Path> stream = directoryStream(path, filter);
                directories.add(stream);
                return stream;
            }
        }

        private DirectoryStream<Path> directoryStream(
                Path path, DirectoryStream.Filter<? super Path> filter) throws IOException {
            checkAccess(path);
            DirectoryStream<Path> stream = Files.newDirectoryStream(unwrap(path));
            return new DirectoryStream<>() {
                @Override
                public void close() throws IOException {
                    try {
                        stream.close();
                    } finally {
                        directories.remove(this);
                    }
                }

                @Override
                public Iterator<Path> iterator() {
                    Iterator<Path> iterator = stream.iterator();
                    return new Iterator<>() {
                        private Path next;

                        @Override
                        public boolean hasNext() {
                            while (next == null && iterator.hasNext()) {
                                Path item = wrap(iterator.next());
                                try {
                                    if (source.visible(name(item)) && filter.accept(item))
                                        next = item;
                                } catch (IOException exception) {
                                    throw new java.nio.file.DirectoryIteratorException(exception);
                                }
                            }
                            return next != null;
                        }

                        @Override
                        public Path next() {
                            if (!hasNext()) throw new NoSuchElementException();
                            Path item = next;
                            next = null;
                            return item;
                        }
                    };
                }
            };
        }

        @Override
        public void createDirectory(Path path, FileAttribute<?>... attrs) {
            throw new ReadOnlyFileSystemException();
        }

        @Override
        public void delete(Path path) {
            throw new ReadOnlyFileSystemException();
        }

        @Override
        public void copy(Path source, Path target, java.nio.file.CopyOption... options) {
            throw new ReadOnlyFileSystemException();
        }

        @Override
        public void move(Path source, Path target, java.nio.file.CopyOption... options) {
            throw new ReadOnlyFileSystemException();
        }

        @Override
        public boolean isSameFile(Path first, Path second) throws IOException {
            unwrap(first);
            if (second.getFileSystem() != MigrationFileSystem.this) return false;
            checkAccess(first);
            checkAccess(second);
            return Files.isSameFile(unwrap(first), unwrap(second));
        }

        @Override
        public boolean isHidden(Path path) throws IOException {
            return Files.isHidden(unwrap(path));
        }

        @Override
        public FileStore getFileStore(Path path) throws IOException {
            return Files.getFileStore(unwrap(path));
        }

        @Override
        public void checkAccess(Path path, AccessMode... modes) throws IOException {
            if (!source.visible(name(path))) throw new NoSuchFileException(path.toString());
            for (AccessMode mode : modes)
                if (mode != AccessMode.READ) throw new ReadOnlyFileSystemException();
            delegate.provider().checkAccess(unwrap(path), modes);
        }

        @Override
        public <V extends FileAttributeView> V getFileAttributeView(
                Path path, Class<V> type, LinkOption... options) {
            if (type != java.nio.file.attribute.BasicFileAttributeView.class) return null;
            return type.cast(
                    new java.nio.file.attribute.BasicFileAttributeView() {
                        @Override
                        public String name() {
                            return "basic";
                        }

                        @Override
                        public BasicFileAttributes readAttributes() throws IOException {
                            return Provider.this.readAttributes(
                                    path, BasicFileAttributes.class, options);
                        }

                        @Override
                        public void setTimes(
                                java.nio.file.attribute.FileTime modified,
                                java.nio.file.attribute.FileTime accessed,
                                java.nio.file.attribute.FileTime created) {
                            throw new ReadOnlyFileSystemException();
                        }
                    });
        }

        @Override
        public <A extends BasicFileAttributes> A readAttributes(
                Path path, Class<A> type, LinkOption... options) throws IOException {
            if (type != BasicFileAttributes.class)
                throw new UnsupportedOperationException("Only basic attributes are supported");
            checkAccess(path);
            return type.cast(
                    new Attributes(
                            name(path),
                            Files.readAttributes(
                                    unwrap(path), BasicFileAttributes.class, options)));
        }

        @Override
        public Map<String, Object> readAttributes(Path path, String attrs, LinkOption... options)
                throws IOException {
            checkAccess(path);
            Map<String, Object> attributes = Files.readAttributes(unwrap(path), attrs, options);
            if (attributes.containsKey("size") && Files.isRegularFile(unwrap(path), options)) {
                attributes = new java.util.HashMap<>(attributes);
                attributes.put("size", source.size(name(path)));
            }
            return attributes;
        }

        @Override
        public void setAttribute(Path path, String attribute, Object value, LinkOption... options) {
            throw new ReadOnlyFileSystemException();
        }
    }

    private final class Attributes implements BasicFileAttributes {
        private final String name;
        private final BasicFileAttributes original;
        private long size = -1;

        private Attributes(String name, BasicFileAttributes original) {
            this.name = name;
            this.original = original;
        }

        @Override
        public FileTime lastModifiedTime() {
            return original.lastModifiedTime();
        }

        @Override
        public FileTime lastAccessTime() {
            return original.lastAccessTime();
        }

        @Override
        public FileTime creationTime() {
            return original.creationTime();
        }

        @Override
        public boolean isRegularFile() {
            return original.isRegularFile();
        }

        @Override
        public boolean isDirectory() {
            return original.isDirectory();
        }

        @Override
        public boolean isSymbolicLink() {
            return original.isSymbolicLink();
        }

        @Override
        public boolean isOther() {
            return original.isOther();
        }

        @Override
        public synchronized long size() {
            if (!original.isRegularFile()) return original.size();
            // Directory walks inspect types without demanding every class body in the mod.
            if (size < 0) {
                try {
                    size = source.size(name);
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }
            return size;
        }

        @Override
        public Object fileKey() {
            return original.fileKey();
        }
    }

    private final class Bytes implements SeekableByteChannel {
        private final byte[] bytes;
        private long position;
        private volatile boolean open = true;

        private Bytes(byte[] bytes) {
            this.bytes = bytes;
        }

        private void check() throws ClosedChannelException {
            if (!isOpen()) throw new ClosedChannelException();
        }

        @Override
        public boolean isOpen() {
            return open && MigrationFileSystem.this.isOpen();
        }

        @Override
        public synchronized void close() {
            open = false;
        }

        @Override
        public synchronized int read(ByteBuffer target) throws IOException {
            check();
            if (target.isReadOnly()) throw new IllegalArgumentException("Read-only target buffer");
            if (!target.hasRemaining()) return 0;
            if (position >= bytes.length) return -1;
            int size = Math.min(target.remaining(), bytes.length - (int) position);
            target.put(bytes, (int) position, size);
            position += size;
            return size;
        }

        @Override
        public synchronized int write(ByteBuffer source) throws IOException {
            check();
            throw new NonWritableChannelException();
        }

        @Override
        public synchronized long position() throws IOException {
            check();
            return position;
        }

        @Override
        public synchronized SeekableByteChannel position(long position) throws IOException {
            check();
            if (position < 0) throw new IllegalArgumentException("Negative channel position");
            this.position = position;
            return this;
        }

        @Override
        public synchronized long size() throws IOException {
            check();
            return bytes.length;
        }

        @Override
        public synchronized SeekableByteChannel truncate(long size) throws IOException {
            check();
            if (size < 0) throw new IllegalArgumentException("Negative channel size");
            throw new NonWritableChannelException();
        }
    }
}
