package finance.storage;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class StorageLock implements AutoCloseable {
    static final String FILE_NAME = "finance.lock";
    private final FileChannel channel;

    private StorageLock(FileChannel channel) {
        this.channel = channel;
    }

    public static StorageLock acquire(Path root) {
        try {
            Files.createDirectories(root);
            if (!Files.isDirectory(root, NOFOLLOW_LINKS))
                throw new IOException("Invalid storage directory.");
            Path file = root.resolve(FILE_NAME);
            if (!Files.notExists(file, NOFOLLOW_LINKS)
                    && !Files.isRegularFile(file, NOFOLLOW_LINKS)) {
                throw new IOException("Invalid storage lock file.");
            }
            FileChannel channel = FileChannel.open(file, CREATE, WRITE, NOFOLLOW_LINKS);
            try {
                if (channel.tryLock() == null) throw new IOException("Storage is already in use.");
                return new StorageLock(channel);
            } catch (IOException | RuntimeException failure) {
                channel.close();
                throw failure;
            }
        } catch (OverlappingFileLockException failure) {
            throw new UncheckedIOException(new IOException("Storage is already in use.", failure));
        } catch (IOException failure) {
            throw new UncheckedIOException(
                    "Could not acquire storage lock: " + failure.getMessage(), failure);
        }
    }

    @Override
    public void close() throws IOException {
        // Closing releases the OS lock. Never unlink the shared lock inode.
        channel.close();
    }
}
