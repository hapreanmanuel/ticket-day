package ticketday.wallets.service;

import org.springframework.stereotype.Service;
import ticketday.wallets.model.SafeguardingReport;
import ticketday.wallets.repository.WalletRepository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * The daily safeguarding report: the money the broker holds for its players, which it must keep apart
 * from its own and report to the regulator. Payouts, top-ups and settlements keep running while it
 * reads.
 */
@Service
public class SafeguardingReportService {

    private final DataSource dataSource;
    private final WalletRepository walletRepository;

    public SafeguardingReportService(DataSource dataSource, WalletRepository walletRepository) {
        this.dataSource = dataSource;
        this.walletRepository = walletRepository;
    }

    /**
     * Steps 1 and 2: stamps the report with the database's time, then reads the total held and each
     * wallet's balance, in one transaction. As given, it reads at READ UNCOMMITTED, chosen so the report
     * never waits behind other transactions' locks.
     *
     * @see Connection#setTransactionIsolation(int)
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-transaction-isolation-levels.html">Transaction isolation levels</a>
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-consistent-read.html">Consistent nonlocking reads</a>
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/commit.html">START TRANSACTION</a>
     */
    public SafeguardingReport run() {
        try (Connection connection = dataSource.getConnection()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_UNCOMMITTED);
            connection.setAutoCommit(false);
            try {
                final LocalDateTime asOf = walletRepository.now(connection);
                final long totalHeld = walletRepository.totalHeld(connection);
                final Map<Long, Long> balances = walletRepository.balances(connection);
                connection.commit();
                return new SafeguardingReport(asOf, totalHeld, balances);
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("safeguarding report failed", e);
        }
    }
}
