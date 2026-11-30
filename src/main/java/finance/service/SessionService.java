package finance.service;

import finance.repository.SessionRepository;

import java.util.Optional;
import java.util.UUID;

public class SessionService {
    private final AuthService auth;
    private final SessionRepository repository;
    private UUID activeUserId;

    public SessionService(AuthService auth, SessionRepository repository) {
        this.auth = auth;
        this.repository = repository;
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
        activeUserId = null;
    }
}
