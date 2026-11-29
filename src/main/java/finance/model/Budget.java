package finance.model;

import java.math.BigDecimal;
import java.util.UUID;

public record Budget(UUID categoryId, BigDecimal limit) {
}
