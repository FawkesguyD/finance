package finance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import finance.model.Config;
import finance.model.User;
import finance.storage.Storage;
import java.security.SecureRandom;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthAndConfigTest {
    private final Storage storage = new Storage();
    private final AuthService auth = new AuthService(storage, storage, new SecureRandom());

    @Test
    void registersOneWalletPerUserWithIndividuallySaltedPasswords() {
        char[] password = "sample-password".toCharArray();
        User alice = auth.register(" alice ", password);
        User bob = auth.register("bob", password);

        assertNotEquals(alice.passwordHash(), bob.passwordHash());
        assertFalse(alice.passwordHash().contains(new String(password)));
        assertFalse(alice.toString().contains(alice.passwordHash()));
        assertEquals(alice, storage.findUserById(alice.id()).orElseThrow());
        assertEquals(alice, auth.authenticate("alice", password));
        assertEquals(alice.id(), storage.findByOwnerId(alice.id()).orElseThrow().ownerId());
        assertThrows(FinanceException.class, () -> auth.register("alice", password));
        assertThrows(FinanceException.class, () -> auth.register("", password));
        assertThrows(FinanceException.class, () -> auth.register("carol", new char[0]));
        assertEquals(2, storage.findAllUsers().size());
        assertEquals(2, storage.findAllWallets().size());
    }

    @Test
    void rejectsBlankRegistrationWithoutChangingExistingPasswordSemantics() {
        assertThrows(
                FinanceException.class, () -> auth.register("blank", " \t\n\u2003".toCharArray()));
        assertTrue(storage.findAllUsers().isEmpty());
        assertTrue(storage.findAllWallets().isEmpty());

        User padded = auth.register("padded", " secret ".toCharArray());
        assertEquals(padded, auth.authenticate("padded", " secret ".toCharArray()));
        assertThrows(
                FinanceException.class, () -> auth.authenticate("padded", "secret".toCharArray()));

        // Legacy hash of a space followed by a tab, with a 16-byte zero salt.
        User legacy =
                new User(
                        UUID.randomUUID(),
                        "legacy",
                        "PBKDF2WithHmacSHA256$600000$AAAAAAAAAAAAAAAAAAAAAA==$"
                                + "yvoXowIEKh6Qx1dUoYpQQgH0gDuESe42GlKrsI74JC0=");
        storage.saveUser(legacy);
        assertEquals(legacy, auth.authenticate("legacy", " \t".toCharArray()));
    }

    @Test
    void savedIdentifierDoesNotAuthorizeAUser() {
        char[] password = "sample-password".toCharArray();
        User user = auth.register("alice", password);
        User previousUser = auth.register("bob", password);
        storage.saveLastUserId(previousUser.id());
        var sessions = new SessionService(auth, storage);

        assertFalse(sessions.isActive());
        assertThrows(FinanceException.class, sessions::currentUserId);
        assertThrows(
                FinanceException.class, () -> sessions.login("alice", "incorrect".toCharArray()));
        assertThrows(FinanceException.class, () -> sessions.login("missing", password));
        assertFalse(sessions.isActive());
        assertEquals(previousUser.id(), sessions.lastUserId().orElseThrow());

        sessions.login("alice", password);
        assertThrows(
                FinanceException.class, () -> sessions.login("bob", "incorrect".toCharArray()));
        assertEquals(user.id(), sessions.currentUserId());
        sessions.logout();
        assertFalse(sessions.isActive());
        assertEquals(user.id(), sessions.lastUserId().orElseThrow());
        assertFalse(new SessionService(auth, storage).isActive());
    }

    @Test
    void initializesDefaultsAndKeepsAConfigurationSnapshot() {
        var service = new ConfigService(storage);
        var defaults = new Config("RUB", "ru-RU", "data.json", "session.json", "reports");
        assertEquals(defaults, storage.loadConfig());

        var updated = new Config("USD", "en-US", "data/state.json", "session.json", "reports");
        storage.saveConfig(updated);
        assertEquals(defaults, service.getConfig());
        assertEquals(updated, new ConfigService(storage).getConfig());
    }

    @Test
    void rejectsInvalidConfigurationWithoutReplacingIt() {
        var invalid = new Config("RUB", "ru-RU", "../data.json", "session.json", "reports");
        storage.saveConfig(invalid);
        assertTrue(
                assertThrows(FinanceException.class, () -> new ConfigService(storage))
                        .getMessage()
                        .contains("dataFile"));
        assertEquals(invalid, storage.loadConfig());

        storage.saveConfig(new Config("INVALID", "ru-RU", "data.json", "session.json", "reports"));
        assertThrows(FinanceException.class, () -> new ConfigService(storage));
        storage.saveConfig(
                new Config("RUB", "invalid_locale", "data.json", "session.json", "reports"));
        assertThrows(FinanceException.class, () -> new ConfigService(storage));
        storage.saveConfig(
                new Config("RUB", "ru-RU", "reports/data.json", "session.json", "reports"));
        assertThrows(FinanceException.class, () -> new ConfigService(storage));
    }
}
