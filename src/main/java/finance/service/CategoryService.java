package finance.service;

import finance.model.Budget;
import finance.model.Category;
import finance.model.TransactionType;
import finance.model.Wallet;
import finance.repository.WalletRepository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class CategoryService {
    private final WalletRepository wallets;
    private final WalletService walletService;

    public CategoryService(WalletRepository wallets, WalletService walletService) {
        this.wallets = wallets;
        this.walletService = walletService;
    }

    public Category createCategory(String name, TransactionType type) {
        Wallet wallet = walletService.currentWallet();
        if (name == null || name.isBlank() || type == null) {
            throw new FinanceException("Category name and type are required.");
        }
        String normalizedName = name.strip();
        if (findByName(wallet, normalizedName, type).isPresent()) {
            throw new FinanceException("A category with this name and type already exists.");
        }
        Category category = new Category(UUID.randomUUID(), normalizedName, type);
        wallets.saveWallet(withCategory(wallet, category));
        return category;
    }

    public List<Category> categories() {
        return walletService.currentWallet().categories();
    }

    public Category category(UUID categoryId) {
        return WalletService.requireCategory(walletService.currentWallet(), categoryId);
    }

    public void setBudget(UUID categoryId, BigDecimal limit) {
        Wallet wallet = walletService.currentWallet();
        Category category = WalletService.requireCategory(wallet, categoryId);
        if (category.type() != TransactionType.EXPENSE) {
            throw new FinanceException("Budgets are only available for expense categories.");
        }
        WalletService.requirePositive(limit, "Budget limit");
        List<Budget> budgets = new ArrayList<>(wallet.budgets());
        budgets.removeIf(budget -> categoryId.equals(budget.categoryId()));
        budgets.add(new Budget(categoryId, limit));
        wallets.saveWallet(new Wallet(wallet.id(), wallet.ownerId(), wallet.transactions(), wallet.categories(), budgets));
    }

    public Optional<Budget> budget(UUID categoryId) {
        Wallet wallet = walletService.currentWallet();
        WalletService.requireCategory(wallet, categoryId);
        return WalletService.budgetOf(wallet, categoryId);
    }

    static Optional<Category> findByName(Wallet wallet, String name, TransactionType type) {
        return wallet.categories().stream()
                .filter(category -> category.type() == type && category.name().equalsIgnoreCase(name)).findFirst();
    }

    static Wallet withCategory(Wallet wallet, Category category) {
        List<Category> categories = new ArrayList<>(wallet.categories());
        categories.add(category);
        return new Wallet(wallet.id(), wallet.ownerId(), wallet.transactions(), categories, wallet.budgets());
    }
}
