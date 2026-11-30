package finance.service;

import finance.model.Category;
import finance.model.FinanceReport;
import finance.model.FinanceReport.BudgetStatistics;
import finance.model.Transaction;
import finance.model.TransactionType;
import finance.model.Wallet;
import finance.repository.ReportRepository;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public class ReportService {
    private final WalletService wallets;
    private final ReportRepository repository;

    public ReportService(WalletService wallets, ReportRepository repository) {
        this.wallets = wallets;
        this.repository = repository;
    }

    public FinanceReport generate() {
        Wallet wallet = wallets.currentWallet();
        return generate(wallet, wallet.categories());
    }

    public Path export() {
        FinanceReport report = generate();
        try {
            return repository.exportReport(report);
        } catch (UncheckedIOException exception) {
            throw new FinanceException(
                    "Could not export report: " + exception.getMessage(), exception);
        }
    }

    public FinanceReport generateForCategories(Collection<UUID> categoryIds) {
        Wallet wallet = wallets.currentWallet();
        if (categoryIds == null || categoryIds.isEmpty()) {
            throw new FinanceException("Select at least one category.");
        }
        return generate(
                wallet,
                categoryIds.stream()
                        .distinct()
                        .map(id -> WalletService.requireCategory(wallet, id))
                        .toList());
    }

    private static FinanceReport generate(Wallet wallet, Collection<Category> categories) {
        Map<UUID, Category> selected = new LinkedHashMap<>();
        categories.forEach(category -> selected.put(category.id(), category));
        Map<UUID, BigDecimal> totals = new HashMap<>();
        BigDecimal income = BigDecimal.ZERO;
        BigDecimal expenses = BigDecimal.ZERO;
        for (Transaction transaction : wallet.transactions()) {
            if (!selected.containsKey(transaction.categoryId())) {
                continue;
            }
            totals.merge(transaction.categoryId(), transaction.amount(), BigDecimal::add);
            if (transaction.type() == TransactionType.INCOME) {
                income = income.add(transaction.amount());
            } else {
                expenses = expenses.add(transaction.amount());
            }
        }
        var categoryTotals =
                categories.stream()
                        .map(
                                category ->
                                        new FinanceReport.CategoryTotal(
                                                category,
                                                totals.getOrDefault(
                                                        category.id(), BigDecimal.ZERO)))
                        .toList();
        var budgets =
                wallet.budgets().stream()
                        .filter(budget -> selected.containsKey(budget.categoryId()))
                        .map(
                                budget -> {
                                    BigDecimal spent =
                                            totals.getOrDefault(
                                                    budget.categoryId(), BigDecimal.ZERO);
                                    return new BudgetStatistics(
                                            selected.get(budget.categoryId()),
                                            budget.limit(),
                                            spent,
                                            budget.limit().subtract(spent));
                                })
                        .toList();
        return new FinanceReport(
                income, expenses, income.subtract(expenses), categoryTotals, budgets);
    }
}
