package mov.movblock.resources;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.ReadOnlyFileSystemException;
import java.nio.file.StandardOpenOption;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.spi.FileSystemProvider;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/** A read-only mod-root view using the same migrated streams as Knot and Mixin. */
public final class MigrationFileSystem extends FileSystem {
    private final FileSystem delegate;
    private final DemandMigration.Source source;
    private final Provider provider = new Provider();

    private MigrationFileSystem(Path root, DemandMigration.Source source) {
        delegate = root.getFileSystem();
        this.source = source;
    }

    public static Path root(Path root, DemandMigration.Source source) {
        return new MigrationFileSystem(root, source).wrap(root);
    }

    private ViewPath wrap(Path path) {
        return path == null ? null : new ViewPath(path);
    }

    private Path unwrap(Path path) {
        return ((ViewPath) path).delegate;
    }

    private String name(Path path) {
        return unwrap(path).toAbsolutePath().toString().replaceFirst("^/", "");
    }

    @Override
    public FileSystemProvider provider() {
        return provider;
    }

    @Override
    public void close() {
        throw new UnsupportedOperationException("Mod roots live for the loader lifetime");
    }

    @Override
    public boolean isOpen() {
        return delegate.isOpen();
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
    public WatchService newWatchService() throws IOException {
        return delegate.newWatchService();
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
            return delegate.toUri();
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
            return delegate.register(watcher, events, modifiers);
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

    private final class Provider extends FileSystemProvider {
        @Override
        public String getScheme() {
            return "create-bridge";
        }

        @Override
        public FileSystem newFileSystem(URI uri, Map<String, ?> env) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileSystem getFileSystem(URI uri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Path getPath(URI uri) {
            throw new UnsupportedOperationException();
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
            checkAccess(path);
            DirectoryStream<Path> stream = Files.newDirectoryStream(unwrap(path));
            return new DirectoryStream<>() {
                @Override
                public void close() throws IOException {
                    stream.close();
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
            checkAccess(path);
            return Files.readAttributes(unwrap(path), type, options);
        }

        @Override
        public Map<String, Object> readAttributes(Path path, String attrs, LinkOption... options)
                throws IOException {
            checkAccess(path);
            return Files.readAttributes(unwrap(path), attrs, options);
        }

        @Override
        public void setAttribute(Path path, String attribute, Object value, LinkOption... options) {
            throw new ReadOnlyFileSystemException();
        }
    }

    private static final class Bytes implements SeekableByteChannel {
        private final ByteBuffer bytes;
        private long position;
        private boolean open = true;

        private Bytes(byte[] bytes) {
            this.bytes = ByteBuffer.wrap(bytes);
        }

        private void check() throws ClosedChannelException {
            if (!open) throw new ClosedChannelException();
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
        }

        @Override
        public int read(ByteBuffer target) throws IOException {
            check();
            if (!target.hasRemaining()) return 0;
            if (position >= bytes.limit()) return -1;
            int size = Math.min(target.remaining(), bytes.limit() - (int) position);
            target.put(bytes.array(), (int) position, size);
            position += size;
            return size;
        }

        @Override
        public int write(ByteBuffer source) {
            throw new ReadOnlyFileSystemException();
        }

        @Override
        public long position() throws IOException {
            check();
            return position;
        }

        @Override
        public SeekableByteChannel position(long position) throws IOException {
            check();
            if (position < 0) throw new IllegalArgumentException("Negative channel position");
            this.position = position;
            return this;
        }

        @Override
        public long size() throws IOException {
            check();
            return bytes.limit();
        }

        @Override
        public SeekableByteChannel truncate(long size) {
            throw new ReadOnlyFileSystemException();
        }
    }
}
