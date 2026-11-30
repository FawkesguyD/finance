package finance.model;

import java.math.BigDecimal;
import java.util.List;

public record FinanceReport(
        BigDecimal income,
        BigDecimal expenses,
        BigDecimal balance,
        List<CategoryTotal> categoryTotals,
        List<BudgetStatistics> budgets) {
    public FinanceReport {
        categoryTotals = List.copyOf(categoryTotals);
        budgets = List.copyOf(budgets);
    }

    public record CategoryTotal(Category category, BigDecimal total) {}

    public record BudgetStatistics(
            Category category, BigDecimal limit, BigDecimal spent, BigDecimal remaining) {}
}
