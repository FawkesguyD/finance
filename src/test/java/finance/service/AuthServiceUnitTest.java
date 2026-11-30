package finance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import finance.model.User;
import finance.model.Wallet;
import finance.repository.UserRepository;
import finance.repository.WalletRepository;
import java.security.SecureRandom;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AuthServiceUnitTest {
    private static final String PASSWORD = "unit-test-password";
    // Precomputed for PASSWORD with a 16-byte zero salt, independent of registration.
    private static final User ALICE =
            new User(
                    new UUID(0, 1),
                    "alice",
                    "PBKDF2WithHmacSHA256$600000$AAAAAAAAAAAAAAAAAAAAAA==$GK6Og1WygRfpGjbd9P4tKRXozRN+w8bwryGN6SrFV9Q=");

    private final UserRepository users = mock(UserRepository.class);
    private final WalletRepository wallets = mock(WalletRepository.class);
    private final AuthService auth = new AuthService(users, wallets, new SecureRandom());

    @Test
    void registrationPersistsNormalizedUserAndEmptyOwnedWallet() {
        User registered = auth.register("  alice  ", PASSWORD.toCharArray());

        assertEquals("alice", registered.login());
        assertFalse(registered.passwordHash().contains(PASSWORD));
        verify(users).existsByLogin("alice");
        verify(users).saveUser(registered);

        var saved = ArgumentCaptor.forClass(Wallet.class);
        verify(wallets).saveWallet(saved.capture());
        Wallet wallet = saved.getValue();
        assertEquals(
                new Wallet(wallet.id(), registered.id(), List.of(), List.of(), List.of()), wallet);
    }

    @Test
    void duplicateNormalizedLoginDoesNotWriteUserOrWallet() {
        when(users.existsByLogin("alice")).thenReturn(true);

        var error =
                assertThrows(
                        FinanceException.class,
                        () -> auth.register(" alice ", PASSWORD.toCharArray()));

        assertEquals("Login is already in use.", error.getMessage());
        verify(users).existsByLogin("alice");
        verifyNoMoreInteractions(users);
        verifyNoInteractions(wallets);
    }

    @Test
    void authenticatesStoredUserWithCorrectPasswordAndPaddedLogin() {
        when(users.findByLogin("alice")).thenReturn(Optional.of(ALICE));

        assertSame(ALICE, auth.authenticate(" alice ", PASSWORD.toCharArray()));
    }

    @Test
    void rejectsWrongPasswordAndUnknownLoginWithTheSameMessage() {
        when(users.findByLogin("alice")).thenReturn(Optional.of(ALICE));
        when(users.findByLogin("unknown")).thenReturn(Optional.empty());

        var badPassword =
                assertThrows(
                        FinanceException.class,
                        () -> auth.authenticate("alice", "wrong-password".toCharArray()));
        var unknownLogin =
                assertThrows(
                        FinanceException.class,
                        () -> auth.authenticate("unknown", PASSWORD.toCharArray()));

        assertEquals("Invalid login or password.", badPassword.getMessage());
        assertEquals(badPassword.getMessage(), unknownLogin.getMessage());
    }
}
