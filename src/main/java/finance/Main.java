package finance;

import finance.presenter.FinancePresenter;
import finance.service.AuthService;
import finance.service.CategoryService;
import finance.service.ConfigService;
import finance.service.FinanceException;
import finance.service.ReportService;
import finance.service.SessionService;
import finance.service.TransferService;
import finance.service.WalletService;
import finance.storage.Storage;
import finance.storage.StorageLock;
import finance.view.ConsoleView;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;

public class Main {
    public static void main(String[] args) {
        Console console = System.console();
        Path root = Path.of(".finance");
        try (var lock = StorageLock.acquire(root);
                BufferedReader input = new BufferedReader(new InputStreamReader(System.in))) {
            var storage = new Storage(root);
            var config = new ConfigService(storage).getConfig();
            storage.loadState();
            var auth = new AuthService(storage, storage, new SecureRandom());
            var sessions = new SessionService(auth, storage, () -> storage.findAllUsers().size());
            Clock clock = Clock.systemUTC();
            var walletService = new WalletService(storage, sessions, clock);
            var categoryService = new CategoryService(storage, walletService);
            var reportService = new ReportService(walletService, storage);
            var transferService = new TransferService(storage, storage, walletService, clock);
            var view =
                    new ConsoleView(
                            input, new PrintWriter(System.out, true), console, config.currency());
            new FinancePresenter(
                            view,
                            auth,
                            sessions,
                            walletService,
                            categoryService,
                            reportService,
                            transferService)
                    .run();
        } catch (IOException exception) {
            System.err.println("Console I/O error: " + exception.getMessage());
            System.exit(1);
        } catch (FinanceException | UncheckedIOException exception) {
            System.err.println("Application error: " + exception.getMessage());
            System.exit(1);
        }
    }
}
