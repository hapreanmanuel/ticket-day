package ticketday.wallets.service;

import org.springframework.stereotype.Service;
import ticketday.wallets.repository.WalletRepository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/** Payouts from a player's wallet to their bank account. */
@Service
public class PayoutService {

    private final DataSource dataSource;
    private final WalletRepository walletRepository;

    public PayoutService(DataSource dataSource, WalletRepository walletRepository) {
        this.dataSource = dataSource;
        this.walletRepository = walletRepository;
    }

    /**
     * Step 4: takes the amount out of the player's wallet if the balance covers it, and returns whether
     * it did. Runs in its own transaction, at the server's default level, REPEATABLE READ. As given, it
     * checks the balance, then writes the new one: each part is correct on its own.
     *
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html">Locking reads</a>
     */
    public boolean withdraw(long playerId, long amountCents) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                final long balance = walletRepository.balance(connection, playerId);
                if (balance < amountCents) {
                    connection.rollback();
                    return false;
                }
                walletRepository.setBalance(connection, playerId, balance - amountCents);
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("withdrawal failed for player " + playerId, e);
        }
    }
}
