package finance.service;

import static finance.model.TransactionType.EXPENSE;
import static finance.model.TransactionType.INCOME;
import static org.junit.jupiter.api.Assertions.*;

import finance.model.Budget;
import finance.model.Category;
import finance.model.Config;
import finance.model.Transaction;
import finance.model.Wallet;
import finance.storage.Storage;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WalletSnapshotTest {
    @TempDir Path temp;

    @Test
    void externalRoundTripReplacesOnlyActiveWalletAndPreservesRepeatedExpenses() throws Exception {
        Storage storage = new Storage(temp.resolve("store"));
        storage.saveConfig(new Config("USD", "en-US", "data.json", "session.json", "reports"));
        AuthService auth = new AuthService(storage, storage, new SecureRandom());
        char[] password = "snapshot-test-secret".toCharArray();
        var source = auth.register("source-user", password);
        var target = auth.register("target-user", password);
        SessionService sessions = new SessionService(auth, storage);
        WalletService service = new WalletService(storage, sessions, Clock.systemUTC());
        assertThrows(FinanceException.class, service::exportSnapshot);
        sessions.login(source.login(), password);
        Category expense = new Category(UUID.randomUUID(), "Food \"/\"", EXPENSE);
        Category income = new Category(UUID.randomUUID(), expense.name(), INCOME);
        List<Transaction> repeated = List.of(expense(expense), expense(expense));
        Wallet original =
                new Wallet(
                        service.currentWallet().id(),
                        source.id(),
                        repeated,
                        List.of(expense, income),
                        List.of(new Budget(expense.id(), BigDecimal.TEN)));
        storage.saveWallet(original);
        Path exported = Path.of(service.exportSnapshot());
        assertTrue(exported.isAbsolute());
        String text = Files.readString(exported);
        for (String secret :
                List.of(
                        source.id().toString(),
                        original.id().toString(),
                        source.login(),
                        new String(password),
                        source.passwordHash(),
                        "passwordHash")) assertFalse(text.contains(secret));
        Path external = Files.move(exported, temp.resolve("portable wallet.json"));
        sessions.logout();
        assertThrows(FinanceException.class, () -> service.importSnapshot(external.toString()));
        sessions.login(target.login(), password);
        UUID targetWallet = service.currentWallet().id();
        new CategoryService(storage, service).createCategory("obsolete", EXPENSE);
        for (int i = 0; i < 2; i++) {
            service.importSnapshot(external.toString());
            assertEquals(
                    new Wallet(
                            targetWallet,
                            target.id(),
                            repeated,
                            original.categories(),
                            original.budgets()),
                    service.currentWallet());
            assertEquals(original, storage.findByOwnerId(source.id()).orElseThrow());
        }
    }

    private static Transaction expense(Category category) {
        return new Transaction(
                UUID.randomUUID(), category.id(), EXPENSE, new BigDecimal("1.20"), Instant.EPOCH);
    }

    @Test
    void rejectsMalformedSnapshotsWithoutChangingWallet() throws Exception {
        Storage storage = new Storage();
        Category category = new Category(UUID.randomUUID(), "Food", EXPENSE);
        Wallet before =
                new Wallet(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        List.of(expense(category)),
                        List.of(category),
                        List.of());
        storage.saveWallet(before);
        Path file = temp.resolve("bad.json");
        String cat =
                "{\"id\":\"%s\",\"name\":\"Food\",\"type\":\"EXPENSE\"}".formatted(category.id());
        String tx =
                "{\"id\":\"%s\",\"type\":\"EXPENSE\",\"categoryId\":\"%s\",\"amount\":\"1.20\",\"createdAt\":\"%s\"}"
                        .formatted(UUID.randomUUID(), category.id(), Instant.EPOCH);
        String budget = "{\"categoryId\":\"%s\",\"limit\":\"10\"}".formatted(category.id());
        String valid =
                "{\"format\":\"wallet-v1\",\"categories\":[%s],\"transactions\":[%s],\"budgets\":[%s]}"
                        .formatted(cat, tx, budget);
        for (String bad :
                List.of(
                        valid.replace(cat, cat + "," + cat),
                        valid.replace(
                                cat,
                                cat
                                        + ","
                                        + cat.replace("Food", "FOOD")
                                                .replace(
                                                        category.id().toString(),
                                                        UUID.randomUUID().toString())),
                        valid.replace(tx, tx + "," + tx),
                        valid.replace(budget, budget + "," + budget),
                        valid.replace(tx, tx.replace("EXPENSE", "INCOME")),
                        valid.replace(cat, ""),
                        valid.replace("1.20", "1E999999999"),
                        valid.replace("wallet-v1", "unknown"),
                        valid.replace("\"format\":", "\"passwordHash\":\"x\",\"format\":"),
                        valid.replace("\"format\":", "\"format\":null,\"format\":"),
                        valid + "x",
                        valid + " ".repeat(2 * 1024 * 1024))) {
            Files.writeString(file, bad);
            assertThrows(
                    UncheckedIOException.class,
                    () -> storage.importSnapshot(before.ownerId(), file));
            assertSame(before, storage.findByOwnerId(before.ownerId()).orElseThrow());
        }
    }
}
