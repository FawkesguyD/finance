package finance.service;

import finance.model.Budget;
import finance.model.Category;
import finance.model.Transaction;
import finance.model.TransactionType;
import finance.model.Wallet;
import finance.repository.WalletRepository;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class WalletService {
    private final WalletRepository wallets;
    private final SessionService sessions;
    private final Clock clock;

    public WalletService(WalletRepository wallets, SessionService sessions, Clock clock) {
        this.wallets = wallets;
        this.sessions = sessions;
        this.clock = clock;
    }

    public List<String> addIncome(UUID categoryId, BigDecimal amount) {
        return addTransaction(categoryId, amount, TransactionType.INCOME);
    }

    public List<String> addExpense(UUID categoryId, BigDecimal amount) {
        return addTransaction(categoryId, amount, TransactionType.EXPENSE);
    }

    public BigDecimal balance() {
        return balanceOf(currentWallet());
    }

    public List<Transaction> history() {
        return currentWallet().transactions();
    }

    Wallet currentWallet() {
        return walletOf(sessions.currentUserId());
    }

    public String exportSnapshot() {
        try {
            return wallets.exportSnapshot(sessions.currentUserId()).toString();
        } catch (UncheckedIOException e) {
            throw new FinanceException("Could not export wallet snapshot.", e);
        }
    }

    public void importSnapshot(String path) {
        UUID owner = sessions.currentUserId();
        if (path == null || path.isBlank() || path.length() > 4096) {
            throw new FinanceException("A valid snapshot path is required.");
        }
        try {
            wallets.importSnapshot(owner, Path.of(path));
        } catch (InvalidPathException | UncheckedIOException e) {
            throw new FinanceException("Could not import wallet snapshot.");
        }
    }

    Wallet walletOf(UUID ownerId) {
        return wallets.findByOwnerId(ownerId)
                .orElseThrow(() -> new FinanceException("Wallet not found."));
    }

    private List<String> addTransaction(UUID categoryId, BigDecimal amount, TransactionType type) {
        Wallet wallet = currentWallet();
        requirePositive(amount, "Amount");
        Category category = requireCategory(wallet, categoryId);
        if (category.type() != type) {
            throw new FinanceException("Category type does not match the transaction type.");
        }
        Wallet updated = withTransaction(wallet, category, amount, clock.instant());
        List<String> warnings =
                type == TransactionType.EXPENSE
                        ? expenseWarnings(wallet, updated, category)
                        : List.of();
        wallets.saveWallet(updated);
        return warnings;
    }

    static Wallet withTransaction(
            Wallet wallet, Category category, BigDecimal amount, Instant time) {
        List<Transaction> transactions = new ArrayList<>(wallet.transactions());
        transactions.add(
                new Transaction(UUID.randomUUID(), category.id(), category.type(), amount, time));
        return new Wallet(
                wallet.id(), wallet.ownerId(), transactions, wallet.categories(), wallet.budgets());
    }

    static BigDecimal balanceOf(Wallet wallet) {
        BigDecimal balance = BigDecimal.ZERO;
        for (Transaction transaction : wallet.transactions()) {
            balance =
                    transaction.type() == TransactionType.INCOME
                            ? balance.add(transaction.amount())
                            : balance.subtract(transaction.amount());
        }
        return balance;
    }

    static List<String> expenseWarnings(Wallet before, Wallet after, Category category) {
        List<String> warnings = new ArrayList<>(budgetWarnings(before, after, category));
        int previous = balanceOf(before).signum();
        int current = balanceOf(after).signum();
        if (current == 0 && previous > 0) {
            warnings.add("The wallet balance is zero.");
        } else if (current < 0 && previous >= 0) {
            warnings.add("Expenses exceed income; the wallet balance is negative.");
        }
        return List.copyOf(warnings);
    }

    static List<String> budgetWarnings(Wallet before, Wallet after, Category category) {
        BudgetLevel current = budgetLevel(after, category.id());
        if (current.compareTo(budgetLevel(before, category.id())) <= 0) {
            return List.of();
        }
        String message =
                switch (current) {
                    case NEAR -> "Budget reached 80%";
                    case FULL -> "Budget reached 100%";
                    case OVER -> "Budget exceeded";
                    case BELOW -> throw new IllegalStateException();
                };
        return List.of(message + " for category: " + category.name() + ".");
    }

    private enum BudgetLevel {
        BELOW,
        NEAR,
        FULL,
        OVER
    }

    private static BudgetLevel budgetLevel(Wallet wallet, UUID categoryId) {
        return budgetOf(wallet, categoryId)
                .map(
                        budget -> {
                            BigDecimal spent =
                                    wallet.transactions().stream()
                                            .filter(
                                                    transaction ->
                                                            categoryId.equals(
                                                                    transaction.categoryId()))
                                            .map(Transaction::amount)
                                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                            int comparison = spent.compareTo(budget.limit());
                            if (comparison > 0) return BudgetLevel.OVER;
                            if (comparison == 0) return BudgetLevel.FULL;
                            return spent.compareTo(budget.limit().multiply(new BigDecimal("0.8")))
                                            >= 0
                                    ? BudgetLevel.NEAR
                                    : BudgetLevel.BELOW;
                        })
                .orElse(BudgetLevel.BELOW);
    }

    static Category requireCategory(Wallet wallet, UUID categoryId) {
        return wallet.categories().stream()
                .filter(category -> category.id().equals(categoryId))
                .findFirst()
                .orElseThrow(() -> new FinanceException("Category not found: " + categoryId + "."));
    }

    static Optional<Budget> budgetOf(Wallet wallet, UUID categoryId) {
        return wallet.budgets().stream()
                .filter(budget -> categoryId.equals(budget.categoryId()))
                .findFirst();
    }

    static void requirePositive(BigDecimal amount, String field) {
        if (amount == null || amount.signum() <= 0) {
            throw new FinanceException(field + " must be positive.");
        }
    }
}
