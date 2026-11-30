package finance.repository;

import java.util.Optional;
import java.util.UUID;

public interface SessionRepository {
    Optional<UUID> loadLastUserId();

    void saveLastUserId(UUID userId);
}
