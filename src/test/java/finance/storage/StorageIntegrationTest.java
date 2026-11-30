package finance.storage;

import static finance.model.TransactionType.EXPENSE;
import static finance.model.TransactionType.INCOME;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import finance.model.Budget;
import finance.model.Category;
import finance.model.Config;
import finance.model.FinanceReport;
import finance.model.FinanceReport.BudgetStatistics;
import finance.model.FinanceReport.CategoryTotal;
import finance.model.Transaction;
import finance.service.AuthService;
import finance.service.CategoryService;
import finance.service.ConfigService;
import finance.service.FinanceException;
import finance.service.ReportService;
import finance.service.SessionService;
import finance.service.WalletService;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StorageIntegrationTest {
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC);
    private static final String ALICE_PASSWORD = "alice-storage-password";
    private static final String BOB_PASSWORD = "bob-storage-password";

    @TempDir Path directory;

    @Test
    void persistsRegistrationAtSignedOutExitAndRequiresCredentialsAfterRestart() throws Exception {
        var first = open();
        var alice = first.auth.register(" alice ", ALICE_PASSWORD.toCharArray());
        var wallet = first.storage.findByOwnerId(alice.id()).orElseThrow();
        assertFalse(first.sessions.isActive());
        first.sessions.logout();

        assertFalse(Files.readString(directory.resolve("data.json")).contains(ALICE_PASSWORD));
        var restarted = open();
        assertEquals(alice, restarted.storage.findByLogin("alice").orElseThrow());
        assertEquals(List.of(wallet), restarted.storage.findAllWallets());
        assertTrue(restarted.sessions.lastUserId().isEmpty());
        assertThrows(
                FinanceException.class,
                () -> restarted.sessions.login("alice", "wrong".toCharArray()));
        assertFalse(restarted.sessions.isActive());
        assertThrows(FinanceException.class, restarted.wallets::history);
        restarted.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        assertEquals(alice.id(), restarted.sessions.currentUserId());
        assertEquals(BigDecimal.ZERO, restarted.wallets.balance());
    }

    @Test
    void restoresTransactionHistoryRenamedCategoriesAndBudgetStatistics() {
        var first = open();
        first.auth.register("alice", ALICE_PASSWORD.toCharArray());
        first.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        var pay = first.categories.createCategory("Pay", INCOME);
        var food = first.categories.createCategory("Food", EXPENSE);
        first.wallets.addIncome(pay.id(), money("120.50"));
        first.wallets.addExpense(food.id(), money("12.25"));
        first.wallets.addExpense(food.id(), money("12.25"));
        first.categories.setBudget(food.id(), money("30.00"));
        first.categories.renameCategory(food.id(), "Meals \"out\"");
        var originalHistory = first.wallets.history();
        first.sessions.logout();

        var restarted = open();
        restarted.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        var meals = new Category(food.id(), "Meals \"out\"", EXPENSE);
        assertEquals(List.of(pay, meals), restarted.categories.categories());
        assertEquals(
                new Budget(meals.id(), money("30.00")),
                restarted.categories.budget(meals.id()).orElseThrow());

        var history = restarted.wallets.history();
        assertEquals(originalHistory, history);
        assertEquals(
                List.of(pay.id(), meals.id(), meals.id()),
                history.stream().map(Transaction::categoryId).toList());
        assertEquals(
                List.of(INCOME, EXPENSE, EXPENSE),
                history.stream().map(Transaction::type).toList());
        assertEquals(
                List.of(money("120.50"), money("12.25"), money("12.25")),
                history.stream().map(Transaction::amount).toList());
        assertTrue(
                history.stream()
                        .allMatch(transaction -> CLOCK.instant().equals(transaction.createdAt())));
        assertEquals(money("96.00"), restarted.wallets.balance());
        var budget = new BudgetStatistics(meals, money("30.00"), money("24.50"), money("5.50"));
        assertEquals(
                new FinanceReport(
                        money("120.50"),
                        money("24.50"),
                        money("96.00"),
                        List.of(
                                new CategoryTotal(pay, money("120.50")),
                                new CategoryTotal(meals, money("24.50"))),
                        List.of(budget)),
                restarted.reports.generate());
        assertEquals(
                new FinanceReport(
                        BigDecimal.ZERO,
                        money("24.50"),
                        money("-24.50"),
                        List.of(new CategoryTotal(meals, money("24.50"))),
                        List.of(budget)),
                restarted.reports.generateForCategories(List.of(meals.id())));
    }

    @Test
    void keepsUsersWalletsIsolatedAfterReloadEvenWithTheSameCategoryName() {
        var first = open();
        var alice = first.auth.register("alice", ALICE_PASSWORD.toCharArray());
        var bob = first.auth.register("bob", BOB_PASSWORD.toCharArray());
        first.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        var aliceFood = first.categories.createCategory("Food", EXPENSE);
        first.categories.setBudget(aliceFood.id(), money("35.00"));
        first.wallets.addExpense(aliceFood.id(), money("7.50"));
        first.sessions.logout();
        first.sessions.login("bob", BOB_PASSWORD.toCharArray());
        var bobFood = first.categories.createCategory("Food", EXPENSE);
        first.categories.setBudget(bobFood.id(), money("15.00"));
        first.wallets.addExpense(bobFood.id(), money("2.00"));
        first.sessions.logout();

        var restarted = open();
        assertEquals(bob.id(), restarted.sessions.lastUserId().orElseThrow());
        assertFalse(restarted.sessions.isActive());
        assertThrows(FinanceException.class, restarted.reports::generate);

        restarted.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        assertEquals(alice.id(), restarted.sessions.currentUserId());
        assertThrows(
                FinanceException.class,
                () -> restarted.wallets.addExpense(bobFood.id(), money("1.00")));
        assertOnlyExpense(restarted, aliceFood, "7.50", "35.00", "27.50");
        restarted.sessions.logout();

        restarted.sessions.login("bob", BOB_PASSWORD.toCharArray());
        assertThrows(
                FinanceException.class,
                () -> restarted.reports.generateForCategories(List.of(aliceFood.id())));
        assertOnlyExpense(restarted, bobFood, "2.00", "15.00", "13.00");
    }

    @Test
    void startsEmptyWithoutStateFilesAndCreatesThemOnFirstSave() {
        var first = open();
        assertEquals(
                new Config("RUB", "ru-RU", "data.json", "session.json", "reports"), first.config);
        assertTrue(Files.isRegularFile(directory.resolve("config.json")));
        assertFalse(Files.exists(directory.resolve("data.json")));
        assertFalse(Files.exists(directory.resolve("session.json")));
        assertTrue(first.storage.findAllUsers().isEmpty());
        assertTrue(first.storage.findAllWallets().isEmpty());
        assertTrue(first.sessions.lastUserId().isEmpty());

        first.sessions.logout();
        assertTrue(Files.isRegularFile(directory.resolve("data.json")));
        assertTrue(Files.isRegularFile(directory.resolve("session.json")));
        var restarted = open();
        assertTrue(restarted.storage.findAllUsers().isEmpty());
        assertTrue(restarted.storage.findAllWallets().isEmpty());
        assertTrue(restarted.sessions.lastUserId().isEmpty());
    }

    @Test
    void rejectsMalformedDatabaseAndCannotOverwriteItAfterFailedLoad() throws Exception {
        var first = open();
        first.auth.register("alice", ALICE_PASSWORD.toCharArray());
        first.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        first.sessions.logout();
        Path data = directory.resolve("data.json");
        Path session = directory.resolve("session.json");
        byte[] previousHint = Files.readAllBytes(session);
        String malformed = "{\"users\":[";
        Files.writeString(data, malformed);

        var restarted = new Storage(directory);
        new ConfigService(restarted);
        var failure = assertThrows(UncheckedIOException.class, restarted::loadState);
        assertTrue(failure.getMessage().contains("load dataFile"));
        assertTrue(restarted.findAllUsers().isEmpty());
        assertTrue(restarted.findAllWallets().isEmpty());
        assertTrue(restarted.loadLastUserId().isEmpty());
        assertThrows(IllegalStateException.class, restarted::saveState);
        assertEquals(malformed, Files.readString(data));
        assertArrayEquals(previousHint, Files.readAllBytes(session));
    }

    @Test
    void rejectsMalformedSessionWithoutPublishingTheNewDatabaseOrAllowingSave() throws Exception {
        var writer = open();
        var alice = writer.auth.register("alice", ALICE_PASSWORD.toCharArray());
        writer.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        var pay = writer.categories.createCategory("Pay", INCOME);
        writer.storage.saveState();
        var reader = open();
        var previousWallet = reader.storage.findByOwnerId(alice.id()).orElseThrow();

        writer.wallets.addIncome(pay.id(), money("50.00"));
        writer.sessions.logout();
        Path data = directory.resolve("data.json");
        Path session = directory.resolve("session.json");
        String updatedData = Files.readString(data);
        String malformed = "{\"lastUserId\":";
        Files.writeString(session, malformed);

        var failure = assertThrows(UncheckedIOException.class, reader.storage::loadState);
        assertTrue(failure.getMessage().contains("load sessionFile"));
        assertEquals(previousWallet, reader.storage.findByOwnerId(alice.id()).orElseThrow());
        assertEquals(alice.id(), reader.sessions.lastUserId().orElseThrow());
        assertFalse(reader.sessions.isActive());
        assertThrows(IllegalStateException.class, reader.storage::saveState);
        assertEquals(updatedData, Files.readString(data));
        assertEquals(malformed, Files.readString(session));
    }

    @Test
    void loadsCustomConfigurationAndUsesItsDataSessionAndReportPaths() throws Exception {
        String configJson =
                """
                {"currency":"EUR","locale":"de-DE","dataFile":"db/wallets.json",
                 "sessionFile":"auth/last.json","reportsDirectory":"output/finance"}
                """;
        Path configPath = directory.resolve("config.json");
        Files.writeString(configPath, configJson);
        var expected =
                new Config("EUR", "de-DE", "db/wallets.json", "auth/last.json", "output/finance");
        var first = open();
        assertEquals(expected, first.config);
        var alice = first.auth.register("alice", ALICE_PASSWORD.toCharArray());
        first.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        var pay = first.categories.createCategory("Pay", INCOME);
        first.wallets.addIncome(pay.id(), money("42.75"));
        first.sessions.logout();

        assertTrue(Files.isRegularFile(directory.resolve(expected.dataFile())));
        assertTrue(Files.isRegularFile(directory.resolve(expected.sessionFile())));
        var restarted = open();
        assertEquals(expected, restarted.config);
        assertEquals(configJson, Files.readString(configPath));
        assertEquals(alice.id(), restarted.sessions.lastUserId().orElseThrow());
        restarted.sessions.login("alice", ALICE_PASSWORD.toCharArray());
        Path report = restarted.reports.export();
        assertEquals(
                directory.resolve(expected.reportsDirectory()).toRealPath(),
                report.getParent().toRealPath());
        assertTrue(Files.readString(report).contains("Balance: 42.75"));
        assertFalse(Files.exists(directory.resolve("data.json")));
        assertFalse(Files.exists(directory.resolve("session.json")));
        assertFalse(Files.exists(directory.resolve("reports")));
    }

    private Services open() {
        var storage = new Storage(directory);
        var config = new ConfigService(storage).getConfig();
        storage.loadState();
        var auth = new AuthService(storage, storage, new SecureRandom());
        var sessions = new SessionService(auth, storage, () -> storage.findAllUsers().size());
        var wallets = new WalletService(storage, sessions, CLOCK);
        return new Services(
                storage,
                config,
                auth,
                sessions,
                wallets,
                new CategoryService(storage, wallets),
                new ReportService(wallets, storage));
    }

    private static void assertOnlyExpense(
            Services services, Category category, String amount, String limit, String remaining) {
        assertEquals(List.of(category), services.categories.categories());
        var history = services.wallets.history();
        assertEquals(1, history.size());
        assertEquals(category.id(), history.get(0).categoryId());
        assertEquals(money(amount), history.get(0).amount());
        assertEquals(
                new FinanceReport(
                        BigDecimal.ZERO,
                        money(amount),
                        money(amount).negate(),
                        List.of(new CategoryTotal(category, money(amount))),
                        List.of(
                                new BudgetStatistics(
                                        category, money(limit), money(amount), money(remaining)))),
                services.reports.generate());
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }

    private record Services(
            Storage storage,
            Config config,
            AuthService auth,
            SessionService sessions,
            WalletService wallets,
            CategoryService categories,
            ReportService reports) {}
}
