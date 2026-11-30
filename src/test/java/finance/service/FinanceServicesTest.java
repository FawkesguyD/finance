package finance.service;

import static finance.model.TransactionType.EXPENSE;
import static finance.model.TransactionType.INCOME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import finance.model.Category;
import finance.model.TransactionType;
import finance.model.Wallet;
import finance.storage.Storage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FinanceServicesTest {
    private final Storage storage = new Storage();
    private final AuthService auth = new AuthService(storage, storage, new SecureRandom());
    private final SessionService sessions = new SessionService(auth, storage);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC);
    private final WalletService wallets = new WalletService(storage, sessions, clock);
    private final CategoryService categories = new CategoryService(storage, wallets);
    private final ReportService reports = new ReportService(wallets, storage);
    private final TransferService transfers = new TransferService(storage, storage, wallets, clock);
    private final char[] password = "sample-password".toCharArray();

    @BeforeEach
    void signIn() {
        auth.register("alice", password);
        sessions.login("alice", password);
    }

    @Test
    void validatesCategoryNamesTypesAndBudgetLimits() {
        UUID food = category(" Food ", EXPENSE);
        UUID income = category("food", INCOME);
        assertEquals("Food", categories.category(food).name());
        assertEquals(2, categories.categories().size());
        assertThrows(FinanceException.class, () -> category("FOOD", EXPENSE));
        assertThrows(FinanceException.class, () -> category(" ", EXPENSE));
        assertThrows(FinanceException.class, () -> categories.setBudget(income, money("20")));
        assertThrows(FinanceException.class, () -> categories.setBudget(food, BigDecimal.ZERO));
        assertTrue(categories.budget(food).isEmpty());
        categories.setBudget(food, money("10"));
        categories.setBudget(food, money("20"));
        assertEquals(money("20"), categories.budget(food).orElseThrow().limit());
        assertEquals(1, reports.generate().budgets().size());
    }

    @Test
    void recordsExpensesEvenWhenTheyExceedTheBudgetAndBalance() {
        UUID income = category("Pay", INCOME);
        UUID food = category("Food", EXPENSE);
        categories.setBudget(food, money("10.00"));
        assertTrue(wallets.addIncome(income, money("15.00")).isEmpty());
        assertEquals(
                List.of("Budget reached 100% for category: Food."),
                wallets.addExpense(food, money("10.00")));
        var warnings = wallets.addExpense(food, money("7.25"));

        assertEquals(2, warnings.size());
        assertTrue(warnings.get(0).contains("Budget exceeded"));
        assertTrue(warnings.get(1).contains("negative"));
        assertThrows(UnsupportedOperationException.class, () -> warnings.add("Extra warning"));
        assertEquals(money("-2.25"), wallets.balance());
        assertEquals(3, wallets.history().size());
        assertEquals(clock.instant(), wallets.history().get(2).createdAt());
    }

    @Test
    void warnsOncePerBudgetAndBalanceTransition() {
        UUID pay = category("Pay", INCOME);
        UUID food = category("Food", EXPENSE);
        wallets.addIncome(pay, money("10"));
        categories.setBudget(food, money("10"));
        assertTrue(wallets.addExpense(food, money("7.99")).isEmpty());
        assertEquals(
                List.of("Budget reached 80% for category: Food."),
                wallets.addExpense(food, money("0.01")));
        assertTrue(wallets.addExpense(food, money("1")).isEmpty());
        assertEquals(
                List.of("Budget reached 100% for category: Food.", "The wallet balance is zero."),
                wallets.addExpense(food, money("1")));
        var over = wallets.addExpense(food, money("1"));
        assertEquals(2, over.size());
        assertTrue(over.get(0).contains("exceeded"));
        assertTrue(over.get(1).contains("negative"));
        assertTrue(wallets.addExpense(food, money("1")).isEmpty());
        wallets.addIncome(pay, money("3"));
        assertEquals(List.of("The wallet balance is zero."), wallets.addExpense(food, money("1")));
    }

    @Test
    void budgetEditsCompareExistingSpendAgainstOldAndNewLimits() {
        UUID food = category("Food", EXPENSE);
        wallets.addExpense(food, money("8"));
        assertEquals(
                List.of("Budget reached 80% for category: Food."),
                categories.setBudget(food, money("10")));
        assertTrue(categories.setBudget(food, money("9")).isEmpty());
        assertEquals(
                List.of("Budget reached 100% for category: Food."),
                categories.setBudget(food, money("8")));
        assertEquals(
                List.of("Budget exceeded for category: Food."),
                categories.setBudget(food, money("7")));
        assertTrue(categories.setBudget(food, money("7.00")).isEmpty());
        assertTrue(categories.setBudget(food, money("20")).isEmpty());
        assertEquals(
                List.of("Budget exceeded for category: Food."),
                categories.setBudget(food, money("6")));
    }

    @Test
    void renamePreservesHistoryAndBudgetAndValidatesNamesWithinType() {
        UUID food = category("Food", EXPENSE);
        category("Rent", EXPENSE);
        category("Meals", INCOME);
        categories.setBudget(food, money("10"));
        wallets.addExpense(food, money("7"));
        var history = wallets.history();
        assertThrows(FinanceException.class, () -> categories.renameCategory(food, " RENT "));
        assertThrows(FinanceException.class, () -> categories.renameCategory(food, "  "));
        assertEquals("Food", categories.category(food).name());
        categories.renameCategory(food, " Meals ");
        assertEquals(new Category(food, "Meals", EXPENSE), categories.categories().get(0));
        assertEquals(history, wallets.history());
        assertEquals(money("10"), categories.budget(food).orElseThrow().limit());
        assertEquals(
                List.of("Budget reached 80% for category: Meals."),
                wallets.addExpense(food, money("1")));
    }

    @Test
    void rejectsInvalidOperationsAndIsolatesWallets() {
        UUID salary = category("Pay", INCOME);
        wallets.addIncome(salary, money("25"));
        assertThrows(FinanceException.class, () -> wallets.addIncome(salary, BigDecimal.ZERO));
        assertThrows(FinanceException.class, () -> wallets.addIncome(salary, money("-1")));
        assertThrows(FinanceException.class, () -> wallets.addIncome(salary, null));
        assertThrows(FinanceException.class, () -> wallets.addExpense(salary, money("1")));
        assertThrows(
                FinanceException.class, () -> wallets.addIncome(UUID.randomUUID(), money("1")));
        assertEquals(1, wallets.history().size());

        sessions.logout();
        assertThrows(FinanceException.class, wallets::balance);
        assertThrows(FinanceException.class, categories::categories);
        assertThrows(FinanceException.class, reports::generate);
        assertThrows(FinanceException.class, () -> transfers.transfer("alice", money("1")));
        auth.register("bob", password);
        sessions.login("bob", password);
        assertTrue(wallets.history().isEmpty());
        assertTrue(categories.categories().isEmpty());
        assertThrows(FinanceException.class, () -> wallets.addIncome(salary, money("1")));
        assertThrows(FinanceException.class, () -> reports.generateForCategories(List.of(salary)));
    }

    @Test
    void generatesFullAndSelectedCategoryReportsWithoutDoubleCounting() {
        UUID salary = category("Pay", INCOME);
        UUID food = category("Food", EXPENSE);
        UUID rent = category("Rent", EXPENSE);
        UUID unused = category("Travel", EXPENSE);
        categories.setBudget(food, money("12.50"));
        wallets.addIncome(salary, money("25.50"));
        wallets.addExpense(food, money("3.25"));
        wallets.addExpense(food, money("4.75"));
        wallets.addExpense(rent, money("10.00"));

        var full = reports.generate();
        assertEquals(money("25.50"), full.income());
        assertEquals(money("18.00"), full.expenses());
        assertEquals(money("7.50"), full.balance());
        assertEquals(
                List.of(money("25.50"), money("8.00"), money("10.00"), BigDecimal.ZERO),
                full.categoryTotals().stream().map(total -> total.total()).toList());
        assertEquals(unused, full.categoryTotals().get(3).category().id());

        var selected = reports.generateForCategories(List.of(salary, food, food));
        assertEquals(2, selected.categoryTotals().size());
        assertEquals(money("25.50"), selected.income());
        assertEquals(money("8.00"), selected.expenses());
        assertEquals(money("17.50"), selected.balance());
        assertEquals(money("4.50"), selected.budgets().get(0).remaining());
        assertThrows(
                FinanceException.class,
                () -> reports.generateForCategories(List.of(salary, UUID.randomUUID())));
        assertThrows(FinanceException.class, () -> reports.generateForCategories(List.of()));
    }

    @Test
    void exportsTheFullReportAndReturnsTheRepositoryPath() {
        wallets.addIncome(category("Pay", INCOME), money("25.50"));
        UUID food = category("Food", EXPENSE);
        categories.setBudget(food, money("12.50"));
        wallets.addExpense(food, money("3.25"));
        Path path = Path.of("report.txt");
        var exportingReports =
                new ReportService(
                        wallets,
                        report -> {
                            assertEquals(reports.generate(), report);
                            return path;
                        });

        assertEquals(path, exportingReports.export());
    }

    @Test
    void preservesIoDiagnosticsWhenReportExportFails() {
        var failure = new UncheckedIOException(new IOException("Permission denied"));
        var exportingReports =
                new ReportService(
                        wallets,
                        report -> {
                            throw failure;
                        });

        var exception = assertThrows(FinanceException.class, exportingReports::export);
        assertTrue(exception.getMessage().contains("Permission denied"));
        assertSame(failure, exception.getCause());
    }

    @Test
    void transfersFundsAndRecordsBothOperations() {
        auth.register("bob", password);
        wallets.addIncome(category("Pay", INCOME), money("20.00"));
        categories.setBudget(category("Transfers", EXPENSE), money("20"));
        assertTrue(transfers.transfer("bob", money("7.50")).isEmpty());
        assertEquals(
                List.of(
                        "Budget reached 100% for category: Transfers.",
                        "The wallet balance is zero."),
                transfers.transfer("bob", money("12.50")));

        assertEquals(money("0.00"), wallets.balance());
        assertEquals(money("20.00"), reports.generate().expenses());
        var outgoing = wallets.history().get(1);
        assertEquals(EXPENSE, outgoing.type());
        assertEquals("Transfers", categories.category(outgoing.categoryId()).name());
        assertEquals(outgoing.categoryId(), wallets.history().get(2).categoryId());

        sessions.logout();
        sessions.login("bob", password);
        assertEquals(money("20.00"), wallets.balance());
        var incoming = wallets.history().get(0);
        assertEquals(INCOME, incoming.type());
        assertEquals(outgoing.amount(), incoming.amount());
        assertEquals(outgoing.createdAt(), incoming.createdAt());
    }

    @Test
    void rejectedTransfersLeaveBothWalletsUnchanged() {
        auth.register("bob", password);
        wallets.addIncome(category("Pay", INCOME), money("20.00"));
        List<Wallet> before = storage.findAllWallets();

        assertThrows(FinanceException.class, () -> transfers.transfer("bob", money("20.01")));
        assertThrows(FinanceException.class, () -> transfers.transfer("bob", BigDecimal.ZERO));
        assertThrows(FinanceException.class, () -> transfers.transfer("alice", money("1")));
        assertThrows(FinanceException.class, () -> transfers.transfer("missing", money("1")));
        assertEquals(before, storage.findAllWallets());
    }

    @Test
    void repositoryDiscardsBatchIfAnUpdateFailsAfterStagingAnEarlierWallet() {
        Wallet current = storage.findByOwnerId(sessions.currentUserId()).orElseThrow();
        Wallet changed =
                new Wallet(
                        current.id(),
                        current.ownerId(),
                        current.transactions(),
                        List.of(new Category(UUID.randomUUID(), "Pay", INCOME)),
                        List.of());

        assertThrows(
                NullPointerException.class, () -> storage.saveAll(Arrays.asList(changed, null)));
        assertEquals(List.of(current), storage.findAllWallets());
    }

    private UUID category(String name, TransactionType type) {
        return categories.createCategory(name, type).id();
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }
}
