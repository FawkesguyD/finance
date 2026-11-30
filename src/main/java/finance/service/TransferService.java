package finance.service;

import finance.model.Category;
import finance.model.TransactionType;
import finance.model.User;
import finance.model.Wallet;
import finance.repository.UserRepository;
import finance.repository.WalletRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class TransferService {
    private static final String TRANSFER_CATEGORY = "Transfers";
    private final UserRepository users;
    private final WalletRepository wallets;
    private final WalletService walletService;
    private final Clock clock;

    public TransferService(
            UserRepository users,
            WalletRepository wallets,
            WalletService walletService,
            Clock clock) {
        this.users = users;
        this.wallets = wallets;
        this.walletService = walletService;
        this.clock = clock;
    }

    public List<String> transfer(String recipientLogin, BigDecimal amount) {
        Wallet sender = walletService.currentWallet();
        WalletService.requirePositive(amount, "Transfer amount");
        if (recipientLogin == null || recipientLogin.isBlank()) {
            throw new FinanceException("Recipient login is required.");
        }
        User recipient =
                users.findByLogin(recipientLogin.strip())
                        .orElseThrow(() -> new FinanceException("Recipient not found."));
        if (sender.ownerId().equals(recipient.id())) {
            throw new FinanceException("Cannot transfer to your own wallet.");
        }
        Wallet receiver = walletService.walletOf(recipient.id());
        if (WalletService.balanceOf(sender).compareTo(amount) < 0) {
            throw new FinanceException("Insufficient funds for transfer.");
        }

        Instant time = clock.instant();
        Category outgoing = transferCategory(sender, TransactionType.EXPENSE);
        Category incoming = transferCategory(receiver, TransactionType.INCOME);
        Wallet debit = transferEntry(sender, outgoing, amount, time);
        Wallet credit = transferEntry(receiver, incoming, amount, time);
        List<String> warnings = WalletService.expenseWarnings(sender, debit, outgoing);
        wallets.saveAll(List.of(debit, credit));
        return warnings;
    }

    private static Category transferCategory(Wallet wallet, TransactionType type) {
        return CategoryService.findByName(wallet, TRANSFER_CATEGORY, type)
                .orElseGet(() -> new Category(UUID.randomUUID(), TRANSFER_CATEGORY, type));
    }

    private static Wallet transferEntry(
            Wallet wallet, Category category, BigDecimal amount, Instant time) {
        Wallet categorized =
                wallet.categories().contains(category)
                        ? wallet
                        : CategoryService.withCategory(wallet, category);
        return WalletService.withTransaction(categorized, category, amount, time);
    }
}
