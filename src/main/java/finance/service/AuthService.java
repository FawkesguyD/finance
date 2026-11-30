package finance.service;

import finance.model.User;
import finance.model.Wallet;
import finance.repository.UserRepository;
import finance.repository.WalletRepository;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public class AuthService {
    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int ITERATIONS = 600_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;

    private final UserRepository users;
    private final WalletRepository wallets;
    private final SecureRandom random;

    public AuthService(UserRepository users, WalletRepository wallets, SecureRandom random) {
        this.users = users;
        this.wallets = wallets;
        this.random = random;
    }

    public User register(String login, char[] password) {
        if (login == null || login.isBlank()) {
            throw new FinanceException("Login must not be blank.");
        }
        if (password == null || isBlank(password)) {
            throw new FinanceException("Password must not be blank.");
        }
        String normalizedLogin = login.strip();
        if (users.existsByLogin(normalizedLogin)) {
            throw new FinanceException("Login is already in use.");
        }

        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        Base64.Encoder encoder = Base64.getEncoder();
        String passwordHash =
                ALGORITHM
                        + "$"
                        + ITERATIONS
                        + "$"
                        + encoder.encodeToString(salt)
                        + "$"
                        + encoder.encodeToString(deriveKey(password, salt));
        User user = new User(UUID.randomUUID(), normalizedLogin, passwordHash);
        wallets.saveWallet(
                new Wallet(UUID.randomUUID(), user.id(), List.of(), List.of(), List.of()));
        users.saveUser(user);
        return user;
    }

    public User authenticate(String login, char[] password) {
        if (login == null || password == null || password.length == 0) {
            throw new FinanceException("Invalid login or password.");
        }
        User user =
                users.findByLogin(login.strip())
                        .orElseThrow(() -> new FinanceException("Invalid login or password."));
        if (!matches(password, user.passwordHash())) {
            throw new FinanceException("Invalid login or password.");
        }
        return user;
    }

    private static boolean isBlank(char[] password) {
        for (char c : password) {
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) return false;
        }
        return true;
    }

    private static boolean matches(char[] password, String stored) {
        if (stored == null) {
            throw new FinanceException("Invalid stored password hash.");
        }
        String[] parts = stored.split("\\$", -1);
        if (parts.length != 4
                || !ALGORITHM.equals(parts[0])
                || !String.valueOf(ITERATIONS).equals(parts[1])) {
            throw new FinanceException("Invalid stored password hash.");
        }
        try {
            Base64.Decoder decoder = Base64.getDecoder();
            byte[] salt = decoder.decode(parts[2]);
            byte[] expected = decoder.decode(parts[3]);
            if (salt.length != SALT_BYTES || expected.length != KEY_BITS / Byte.SIZE) {
                throw new FinanceException("Invalid stored password hash.");
            }
            return MessageDigest.isEqual(expected, deriveKey(password, salt));
        } catch (IllegalArgumentException exception) {
            throw new FinanceException("Invalid stored password hash.", exception);
        }
    }

    private static byte[] deriveKey(char[] password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException exception) {
            throw new FinanceException("Password hashing failed.", exception);
        } finally {
            spec.clearPassword();
        }
    }
}
