package finance.model;

import java.util.UUID;

public record Category(UUID id, String name, TransactionType type) {
}
