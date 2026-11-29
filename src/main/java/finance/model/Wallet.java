package finance.model;

import java.util.List;
import java.util.UUID;

public record Wallet(
        UUID id,
        UUID ownerId,
        List<Transaction> transactions,
        List<Category> categories,
        List<Budget> budgets
) {
    public Wallet {
        transactions = List.copyOf(transactions);
        categories = List.copyOf(categories);
        budgets = List.copyOf(budgets);
    }
}
