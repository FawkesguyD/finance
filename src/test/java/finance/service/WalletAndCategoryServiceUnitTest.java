package finance.service;

import static finance.model.TransactionType.EXPENSE;
import static finance.model.TransactionType.INCOME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import finance.model.Budget;
import finance.model.Category;
import finance.model.FinanceReport;
import finance.model.FinanceReport.BudgetStatistics;
import finance.model.FinanceReport.CategoryTotal;
import finance.model.Transaction;
import finance.model.User;
import finance.model.Wallet;
import finance.repository.ReportRepository;
import finance.repository.SessionRepository;
import finance.repository.UserRepository;
import finance.repository.WalletRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class WalletAndCategoryServiceUnitTest {
    private static final UUID OWNER = new UUID(0, 1);
    private static final UUID WALLET_ID = new UUID(0, 2);
    private static final Category PAY = new Category(new UUID(0, 3), "Pay", INCOME);
    private static final Category FOOD = new Category(new UUID(0, 4), "Food", EXPENSE);
    private static final Category RENT = new Category(new UUID(0, 5), "Rent", EXPENSE);
    private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");
    private static final Transaction SALARY =
            new Transaction(
                    new UUID(0, 6),
                    PAY.id(),
                    INCOME,
                    new BigDecimal("40.25"),
                    NOW.minusSeconds(60));
    private static final Transaction LUNCH =
            new Transaction(
                    new UUID(0, 7),
                    FOOD.id(),
                    EXPENSE,
                    new BigDecimal("8.00"),
                    NOW.minusSeconds(30));

    private final WalletRepository repository = mock(WalletRepository.class);
    private WalletService wallets;
    private CategoryService categories;

    @BeforeEach
    void signIn() {
        UserRepository users = mock(UserRepository.class);
        // Precomputed for "wallet-test-password" with a 16-byte zero salt.
        User user =
                new User(
                        OWNER,
                        "alice",
                        "PBKDF2WithHmacSHA256$600000$AAAAAAAAAAAAAAAAAAAAAA==$OMsaHlYwCVfpCNwO5nnWxIkVjEb5Flfs/FD3Qe2S6u0=");
        when(users.findByLogin("alice")).thenReturn(Optional.of(user));
        var auth = new AuthService(users, repository, new SecureRandom());
        var sessions = new SessionService(auth, mock(SessionRepository.class));
        sessions.login("alice", "wallet-test-password".toCharArray());
        wallets = new WalletService(repository, sessions, Clock.fixed(NOW, ZoneOffset.UTC));
        categories = new CategoryService(repository, wallets);
    }

    @Test
    void addsIncomeWithTheClockTimestampAndPreservesExistingHistory() {
        Wallet before = givenWallet(List.of(LUNCH), List.of(new Budget(FOOD.id(), BigDecimal.TEN)));
        BigDecimal amount = new BigDecimal("12.50");

        assertTrue(wallets.addIncome(PAY.id(), amount).isEmpty());

        assertAppendedTransaction(before, PAY, amount);
    }

    @Test
    void savesExpenseAndWarnsWhenItBringsTheBalanceToZero() {
        Wallet before = givenWallet(List.of(SALARY, LUNCH), List.of());
        BigDecimal amount = new BigDecimal("32.25");

        assertEquals(List.of("The wallet balance is zero."), wallets.addExpense(RENT.id(), amount));

        assertAppendedTransaction(before, RENT, amount);
    }

    @Test
    void computesBalanceFromStoredIncomeMinusExpensesWithoutWriting() {
        givenWallet(List.of(SALARY, LUNCH), List.of());

        assertEquals(new BigDecimal("32.25"), wallets.balance());

        verify(repository).findByOwnerId(OWNER);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsExpenseAgainstIncomeCategoryWithoutSaving() {
        givenWallet(List.of(), List.of());

        var error =
                assertThrows(
                        FinanceException.class, () -> wallets.addExpense(PAY.id(), BigDecimal.ONE));

        assertEquals("Category type does not match the transaction type.", error.getMessage());
        verify(repository, never()).saveWallet(any());
    }

    @Test
    void rejectsUnknownCategoryWithoutSaving() {
        givenWallet(List.of(), List.of());
        UUID missing = new UUID(0, 99);

        var error =
                assertThrows(
                        FinanceException.class, () -> wallets.addIncome(missing, BigDecimal.ONE));

        assertEquals("Category not found: " + missing + ".", error.getMessage());
        verify(repository, never()).saveWallet(any());
    }

    @Test
    void rejectsZeroNegativeAndMissingAmountsWithoutSaving() {
        givenWallet(List.of(), List.of());

        var zero =
                assertThrows(
                        FinanceException.class, () -> wallets.addIncome(PAY.id(), BigDecimal.ZERO));
        var negative =
                assertThrows(
                        FinanceException.class,
                        () -> wallets.addExpense(FOOD.id(), new BigDecimal("-0.01")));
        var missing =
                assertThrows(FinanceException.class, () -> wallets.addExpense(FOOD.id(), null));

        assertEquals("Amount must be positive.", zero.getMessage());
        assertEquals(zero.getMessage(), negative.getMessage());
        assertEquals(zero.getMessage(), missing.getMessage());
        verify(repository, never()).saveWallet(any());
    }

    @Test
    void propagatesRepositorySaveFailureWithoutRetrying() {
        givenWallet(List.of(), List.of());
        var failure = new UncheckedIOException(new IOException("Wallet store unavailable"));
        doThrow(failure).when(repository).saveWallet(any());

        assertSame(
                failure,
                assertThrows(
                        UncheckedIOException.class,
                        () -> wallets.addIncome(PAY.id(), BigDecimal.ONE)));
        verify(repository).saveWallet(any());
    }

    @Test
    void createsNormalizedCategoryEvenWhenOtherTypeHasSameName() {
        Wallet before =
                givenWallet(List.of(SALARY, LUNCH), List.of(new Budget(FOOD.id(), BigDecimal.TEN)));

        Category created = categories.createCategory("  Food  ", INCOME);

        assertEquals("Food", created.name());
        assertEquals(INCOME, created.type());
        assertEquals(
                new Wallet(
                        WALLET_ID,
                        OWNER,
                        before.transactions(),
                        List.of(PAY, FOOD, RENT, created),
                        before.budgets()),
                savedWallet());
    }

    @Test
    void replacesOnlyTheTargetBudgetAndWarnsBasedOnExistingSpending() {
        Budget rentBudget = new Budget(RENT.id(), new BigDecimal("50.00"));
        Wallet before =
                givenWallet(
                        List.of(SALARY, LUNCH),
                        List.of(new Budget(FOOD.id(), new BigDecimal("20.00")), rentBudget));

        List<String> warnings = categories.setBudget(FOOD.id(), BigDecimal.TEN);

        assertEquals(List.of("Budget reached 80% for category: Food."), warnings);
        Wallet saved = savedWallet();
        assertEquals(List.of(rentBudget, new Budget(FOOD.id(), BigDecimal.TEN)), saved.budgets());
        assertEquals(before.transactions(), saved.transactions());
        assertEquals(before.categories(), saved.categories());
    }

    @Test
    void reportsZeroTotalsAndUnspentBudgetWhenThereAreNoTransactions() {
        givenWallet(List.of(), List.of(new Budget(FOOD.id(), BigDecimal.TEN)));
        var reports = new ReportService(wallets, mock(ReportRepository.class));

        FinanceReport report = reports.generate();

        assertEquals(
                new FinanceReport(
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        List.of(
                                new CategoryTotal(PAY, BigDecimal.ZERO),
                                new CategoryTotal(FOOD, BigDecimal.ZERO),
                                new CategoryTotal(RENT, BigDecimal.ZERO)),
                        List.of(
                                new BudgetStatistics(
                                        FOOD, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN))),
                report);
    }

    @Test
    void reportsTotalsByCategoryAndKeepsOverspentBudgetNegative() {
        var rent = new Transaction(new UUID(0, 8), RENT.id(), EXPENSE, new BigDecimal("2.01"), NOW);
        var foodLimit = new BigDecimal("7.99");
        givenWallet(List.of(SALARY, LUNCH, rent), List.of(new Budget(FOOD.id(), foodLimit)));
        var reports = new ReportService(wallets, mock(ReportRepository.class));

        FinanceReport report = reports.generate();

        assertEquals(
                new FinanceReport(
                        SALARY.amount(),
                        new BigDecimal("10.01"),
                        new BigDecimal("30.24"),
                        List.of(
                                new CategoryTotal(PAY, SALARY.amount()),
                                new CategoryTotal(FOOD, LUNCH.amount()),
                                new CategoryTotal(RENT, rent.amount())),
                        List.of(
                                new BudgetStatistics(
                                        FOOD, foodLimit, LUNCH.amount(), new BigDecimal("-0.01")))),
                report);
    }

    private Wallet givenWallet(List<Transaction> transactions, List<Budget> budgets) {
        Wallet wallet =
                new Wallet(WALLET_ID, OWNER, transactions, List.of(PAY, FOOD, RENT), budgets);
        when(repository.findByOwnerId(OWNER)).thenReturn(Optional.of(wallet));
        return wallet;
    }

    private Wallet savedWallet() {
        var saved = ArgumentCaptor.forClass(Wallet.class);
        verify(repository).saveWallet(saved.capture());
        return saved.getValue();
    }

    private void assertAppendedTransaction(Wallet before, Category category, BigDecimal amount) {
        Wallet saved = savedWallet();
        assertEquals(before.transactions().size() + 1, saved.transactions().size());
        Transaction added = saved.transactions().get(before.transactions().size());
        assertNotNull(added.id());
        var expectedHistory = new ArrayList<>(before.transactions());
        expectedHistory.add(
                new Transaction(added.id(), category.id(), category.type(), amount, NOW));
        assertEquals(
                new Wallet(
                        WALLET_ID, OWNER, expectedHistory, before.categories(), before.budgets()),
                saved);
    }
}
