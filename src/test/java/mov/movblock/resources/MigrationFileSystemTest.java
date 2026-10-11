package mov.movblock.resources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.ProviderMismatchException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class MigrationFileSystemTest {
    @TempDir Path directory;
    private final AtomicInteger opens = new AtomicInteger();

    private Path view(byte[] contents) throws Exception {
        Path root = Files.createTempDirectory(directory, "view-");
        Files.write(root.resolve("resource.bin"), new byte[0]);
        return MigrationFileSystem.root(
                        root,
                        new MigrationFileSystem.ResourceView() {
                            @Override
                            public InputStream open(String name) {
                                opens.incrementAndGet();
                                return new ByteArrayInputStream(contents);
                            }

                            @Override
                            public boolean visible(String name) {
                                return true;
                            }
                        })
                .resolve("resource.bin");
    }

    @Test
    void reportsMigratedSizesWithoutDemandingBodiesDuringDirectoryWalks() throws Exception {
        byte[] content = {1, 2, 3, 4, 5};
        Path path = view(content);
        try (FileSystem filesystem = path.getFileSystem()) {
            try (var paths = Files.walk(path.getParent())) {
                assertEquals(1, paths.filter(Files::isRegularFile).count());
            }
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            assertTrue(attributes.isRegularFile());
            assertEquals(0, opens.get());
            assertEquals(content.length, attributes.size());
            assertEquals(content.length, attributes.size());
            assertEquals(1, opens.get());
            assertEquals(content.length, Files.size(path));
            assertEquals((long) content.length, Files.getAttribute(path, "basic:size"));
            try (var channel = Files.newByteChannel(path)) {
                assertEquals(content.length, channel.size());
            }
            assertArrayEquals(content, Files.readAllBytes(path));
        }
    }

    @Test
    void exportsMigratedEntryUrisAndRemovesExportsWhenClosed() throws Exception {
        byte[] content = {4, 3, 2, 1};
        Path path = view(content);
        URI uri;
        try (FileSystem filesystem = path.getFileSystem()) {
            uri = path.toUri();
            assertEquals(filesystem.provider().getScheme(), uri.getScheme());
            assertArrayEquals(content, Files.readAllBytes(Path.of(uri)));
            assertEquals(path, filesystem.provider().getPath(uri));
            assertEquals(filesystem, filesystem.provider().getFileSystem(uri));
            assertEquals(uri, path.toUri());
        }
        assertFalse(Files.exists(Path.of(uri)));
    }

    @Test
    void rejectsOperandsFromOtherViewsAndProviders() throws Exception {
        Path first = view(new byte[] {1});
        Path second =
                MigrationFileSystem.root(
                                Path.of(first.getParent().toUri()),
                                new MigrationFileSystem.ResourceView() {
                                    @Override
                                    public InputStream open(String name) {
                                        return new ByteArrayInputStream(new byte[] {2});
                                    }

                                    @Override
                                    public boolean visible(String name) {
                                        return true;
                                    }
                                })
                        .resolve("resource.bin");
        try (var firstFilesystem = first.getFileSystem();
                var secondFilesystem = second.getFileSystem()) {
            assertFalse(first.equals(second));
            assertThrows(ClassCastException.class, () -> first.compareTo(second));
            assertThrows(ProviderMismatchException.class, () -> first.resolve(second));
            assertThrows(ProviderMismatchException.class, () -> first.relativize(second));
            assertFalse(Files.isSameFile(first, second));
            assertTrue(first.compareTo(first.resolveSibling("z")) < 0);
        }
    }

    @Test
    void honorsReadOnlyChannelExceptionsSeekingAndClosure() throws Exception {
        Path path = view(new byte[] {7, 8, 9});
        try (var filesystem = path.getFileSystem();
                var channel = Files.newByteChannel(path)) {
            assertThrows(
                    NonWritableChannelException.class, () -> channel.write(ByteBuffer.allocate(1)));
            assertThrows(NonWritableChannelException.class, () -> channel.truncate(0));
            assertThrows(IllegalArgumentException.class, () -> channel.position(-1));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> channel.read(ByteBuffer.allocate(0).asReadOnlyBuffer()));
            channel.position(Long.MAX_VALUE);
            assertEquals(-1, channel.read(ByteBuffer.allocate(1)));
            assertEquals(0, channel.read(ByteBuffer.allocate(0)));
            channel.close();
            assertFalse(channel.isOpen());
            assertThrows(ClosedChannelException.class, channel::size);
            assertThrows(ClosedChannelException.class, () -> channel.write(ByteBuffer.allocate(1)));
            assertThrows(ClosedChannelException.class, () -> channel.truncate(0));
        }
    }

    @Test
    void closesOpenChannelsAndDirectoryStreamsWithTheView() throws Exception {
        Path path = view(new byte[] {1, 2, 3});
        try (var channel = Files.newByteChannel(path);
                var directory = Files.newDirectoryStream(path.getParent())) {
            path.getFileSystem().close();
            assertFalse(channel.isOpen());
            assertThrows(ClosedChannelException.class, () -> channel.read(ByteBuffer.allocate(1)));
            assertThrows(IllegalStateException.class, directory::iterator);
        }
    }

    @Test
    void serializesConcurrentReadsThroughOneChannel() throws Exception {
        byte[] content = new byte[65536];
        long expectedSum = 0;
        for (int index = 0; index < content.length; index++) {
            content[index] = (byte) index;
            expectedSum += Byte.toUnsignedInt(content[index]);
        }
        Path path = view(content);
        try (var filesystem = path.getFileSystem();
                var channel = Files.newByteChannel(path);
                var executor = Executors.newFixedThreadPool(4)) {
            var readers = new ArrayList<Future<long[]>>();
            for (int index = 0; index < 4; index++) {
                readers.add(
                        executor.submit(
                                () -> {
                                    ByteBuffer buffer = ByteBuffer.allocate(127);
                                    long count = 0;
                                    long sum = 0;
                                    for (int read; (read = channel.read(buffer)) != -1; ) {
                                        count += read;
                                        buffer.flip();
                                        while (buffer.hasRemaining())
                                            sum += Byte.toUnsignedInt(buffer.get());
                                        buffer.clear();
                                    }
                                    return new long[] {count, sum};
                                }));
            }
            long count = 0;
            long sum = 0;
            for (var reader : readers) {
                long[] read = reader.get(10, TimeUnit.SECONDS);
                count += read[0];
                sum += read[1];
            }
            assertEquals(content.length, count);
            assertEquals(expectedSum, sum);
        }
    }
}
