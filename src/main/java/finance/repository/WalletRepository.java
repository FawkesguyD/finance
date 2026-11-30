package finance.repository;

import finance.model.Wallet;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WalletRepository extends WalletSnapshotRepository {
    void saveWallet(Wallet wallet);

    /** Stores the entire batch or leaves all wallets unchanged on failure. */
    void saveAll(List<Wallet> wallets);

    Optional<Wallet> findWalletById(UUID id);

    Optional<Wallet> findByOwnerId(UUID ownerId);

    List<Wallet> findAllWallets();
}
