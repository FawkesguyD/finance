package finance.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WalletTest {
    @Test
    void protectsAllCollectionsFromExternalMutation() {
        Category category = new Category(UUID.randomUUID(), "Food", TransactionType.EXPENSE);
        Budget budget = new Budget(category.id(), new BigDecimal("100.00"));
        Transaction transaction =
                new Transaction(
                        UUID.randomUUID(),
                        category.id(),
                        category.type(),
                        new BigDecimal("25.50"),
                        Instant.EPOCH);

        var transactions = new ArrayList<>(List.of(transaction));
        var categories = new ArrayList<>(List.of(category));
        var budgets = new ArrayList<>(List.of(budget));
        Wallet wallet =
                new Wallet(UUID.randomUUID(), UUID.randomUUID(), transactions, categories, budgets);

        transactions.clear();
        categories.clear();
        budgets.clear();

        assertEquals(List.of(transaction), wallet.transactions());
        assertEquals(List.of(category), wallet.categories());
        assertEquals(List.of(budget), wallet.budgets());
        assertThrows(UnsupportedOperationException.class, wallet.transactions()::clear);
        assertThrows(UnsupportedOperationException.class, wallet.categories()::clear);
        assertThrows(UnsupportedOperationException.class, wallet.budgets()::clear);
    }
}
