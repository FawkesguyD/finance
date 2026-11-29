package finance.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Transaction(
        UUID id,
        UUID categoryId,
        TransactionType type,
        BigDecimal amount,
        Instant createdAt
) {
}
