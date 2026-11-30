package finance.repository;

import java.nio.file.Path;
import java.util.UUID;

public interface WalletSnapshotRepository {
    Path exportSnapshot(UUID ownerId);

    /** Replaces only this owner's wallet contents, or leaves them unchanged on failure. */
    void importSnapshot(UUID ownerId, Path path);
}
