package finance.service;

import finance.repository.SessionRepository;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntSupplier;

public class SessionService {
    private final AuthService auth;
    private final SessionRepository repository;
    private UUID activeUserId;
    private final IntSupplier registrationCount;
    private int savedCount = -1;

    public SessionService(AuthService auth, SessionRepository repository) {
        // Standalone callers manage their own storage lifecycle.
        this(auth, repository, null);
    }

    public SessionService(
            AuthService auth, SessionRepository repository, IntSupplier registrationCount) {
        this.auth = auth;
        this.repository = repository;
        this.registrationCount = registrationCount;
    }

    public void login(String login, char[] password) {
        UUID userId = auth.authenticate(login, password).id();
        repository.saveLastUserId(userId);
        activeUserId = userId;
    }

    public boolean isActive() {
        return activeUserId != null;
    }

    public UUID currentUserId() {
        if (!isActive()) {
            throw new FinanceException("Sign in to access your wallet.");
        }
        return activeUserId;
    }

    public Optional<UUID> lastUserId() {
        return repository.loadLastUserId();
    }

    public void logout() {
        // While signed out, only registration can change the snapshot.
        if (registrationCount != null) {
            int count = registrationCount.getAsInt();
            if (!isActive() && savedCount == count) return;
            try {
                repository.saveState();
            } catch (UncheckedIOException failure) {
                throw new FinanceException(failure.getMessage(), failure);
            }
            savedCount = count;
        }
        activeUserId = null;
    }
}
