package finance.service;

import finance.model.Budget;
import finance.model.Category;
import finance.model.Transaction;
import finance.model.TransactionType;
import finance.model.Wallet;
import finance.repository.WalletRepository;

import java.math.BigDecimal;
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

    Wallet walletOf(UUID ownerId) {
        return wallets.findByOwnerId(ownerId).orElseThrow(() -> new FinanceException("Wallet not found."));
    }

    private List<String> addTransaction(UUID categoryId, BigDecimal amount, TransactionType type) {
        Wallet wallet = currentWallet();
        requirePositive(amount, "Amount");
        Category category = requireCategory(wallet, categoryId);
        if (category.type() != type) {
            throw new FinanceException("Category type does not match the transaction type.");
        }
        Wallet updated = withTransaction(wallet, category, amount, clock.instant());
        List<String> warnings = type == TransactionType.EXPENSE ? expenseWarnings(updated, category) : List.of();
        wallets.saveWallet(updated);
        return warnings;
    }

    static Wallet withTransaction(Wallet wallet, Category category, BigDecimal amount, Instant time) {
        List<Transaction> transactions = new ArrayList<>(wallet.transactions());
        transactions.add(new Transaction(UUID.randomUUID(), category.id(), category.type(), amount, time));
        return new Wallet(wallet.id(), wallet.ownerId(), transactions, wallet.categories(), wallet.budgets());
    }

    static BigDecimal balanceOf(Wallet wallet) {
        BigDecimal balance = BigDecimal.ZERO;
        for (Transaction transaction : wallet.transactions()) {
            balance = transaction.type() == TransactionType.INCOME
                    ? balance.add(transaction.amount()) : balance.subtract(transaction.amount());
        }
        return balance;
    }

    static List<String> expenseWarnings(Wallet wallet, Category category) {
        List<String> warnings = new ArrayList<>();
        budgetOf(wallet, category.id()).map(Budget::limit).ifPresent(limit -> {
            BigDecimal spent = wallet.transactions().stream()
                    .filter(transaction -> category.id().equals(transaction.categoryId()))
                    .map(Transaction::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (spent.compareTo(limit) > 0) {
                warnings.add("Budget exceeded for category: " + category.name() + ".");
            }
        });
        if (balanceOf(wallet).signum() < 0) {
            warnings.add("Expenses exceed income; the wallet balance is negative.");
        }
        return List.copyOf(warnings);
    }

    static Category requireCategory(Wallet wallet, UUID categoryId) {
        return wallet.categories().stream().filter(category -> category.id().equals(categoryId)).findFirst()
                .orElseThrow(() -> new FinanceException("Category not found: " + categoryId + "."));
    }

    static Optional<Budget> budgetOf(Wallet wallet, UUID categoryId) {
        return wallet.budgets().stream().filter(budget -> categoryId.equals(budget.categoryId())).findFirst();
    }

    static void requirePositive(BigDecimal amount, String field) {
        if (amount == null || amount.signum() <= 0) {
            throw new FinanceException(field + " must be positive.");
        }
    }
}
