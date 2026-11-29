package finance.model;

import java.util.UUID;

public record User(UUID id, String login, String passwordHash) {
    @Override
    public String toString() {
        return "User[id=" + id + ", login=" + login + "]";
    }
}
