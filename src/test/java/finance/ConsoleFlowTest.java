package finance;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import finance.presenter.FinancePresenter;
import finance.service.AuthService;
import finance.service.CategoryService;
import finance.service.ReportService;
import finance.service.SessionService;
import finance.service.TransferService;
import finance.service.WalletService;
import finance.storage.Storage;
import finance.view.ConsoleView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.security.SecureRandom;
import java.time.Clock;
import org.junit.jupiter.api.Test;

class ConsoleFlowTest {
    private final StringWriter output = new StringWriter();

    @Test
    void showsAuthorizationMenuAndExitsOnCommand() throws IOException {
        presenter(" 0 \nunknown\n").run();

        assertTrue(output.toString().contains("Authorization"));
        assertTrue(output.toString().contains("0. Exit"));
        assertFalse(output.toString().contains("[ERROR]"));
        assertFalse(output.toString().contains("Main menu"));
    }

    @Test
    void reportsUnknownCommandAndAcceptsAnotherCommand() throws IOException {
        presenter("unknown\n0\n").run();

        String text = output.toString();
        int error = text.indexOf("[ERROR] Unknown command.");
        assertTrue(error >= 0);
        assertTrue(text.indexOf("Authorization", error) > error);
    }

    @Test
    void exitsWithoutErrorAtEndOfInput() throws IOException {
        presenter("").run();

        assertTrue(output.toString().contains("Authorization"));
        assertFalse(output.toString().contains("[ERROR]"));
    }

    @Test
    void rendersMainMenuIndependentlyOfAuthorization() {
        view("").showMainMenu();

        assertTrue(output.toString().contains("Main menu"));
        assertTrue(output.toString().contains("11. Export full report"));
        assertTrue(output.toString().contains("0. Exit"));
    }

    @Test
    void requiresPasswordThenRunsFinanceCommands() throws IOException {
        presenter(
                        """
                2
                alice
                test-password
                7
                1
                alice
                incorrect
                1
                alice
                test-password
                3
                1
                Salary
                1
                1
                50.25
                8
                1
                10
                7
                0
                """)
                .run();

        String text = output.toString();
        int rejected = text.indexOf("Invalid login or password.");
        int signedIn = text.indexOf("Signed in.");
        assertTrue(rejected >= 0 && signedIn > rejected);
        assertTrue(text.indexOf("Main menu") > signedIn);
        assertTrue(
                text.lines()
                        .map(String::strip)
                        .anyMatch(line -> line.matches("Balance: +50\\.25 RUB")),
                text);
        int signedOut = text.indexOf("Signed out.");
        assertTrue(signedOut >= 0 && text.indexOf("Unknown command.", signedOut) > signedOut);
        assertFalse(text.contains("test-password"));
    }

    @Test
    void exitsWithoutRegisteringWhenInputEndsAtPasswordPrompt() throws IOException {
        presenter("2\nalice\n").run();

        assertTrue(output.toString().contains("Password:"));
        assertFalse(output.toString().contains("Registered."));
        assertFalse(output.toString().contains("[ERROR]"));
    }

    private FinancePresenter presenter(String input) {
        var storage = new Storage();
        var auth = new AuthService(storage, storage, new SecureRandom());
        var sessions = new SessionService(auth, storage);
        Clock clock = Clock.systemUTC();
        var walletService = new WalletService(storage, sessions, clock);
        return new FinancePresenter(
                view(input),
                auth,
                sessions,
                walletService,
                new CategoryService(storage, walletService),
                new ReportService(walletService, storage),
                new TransferService(storage, storage, walletService, clock));
    }

    private ConsoleView view(String input) {
        return new ConsoleView(
                new BufferedReader(new StringReader(input)),
                new PrintWriter(output, true),
                null,
                "RUB");
    }
}
