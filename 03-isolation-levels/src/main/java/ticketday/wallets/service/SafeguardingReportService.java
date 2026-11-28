package ticketday.wallets.service;

import org.springframework.stereotype.Service;
import ticketday.wallets.model.SafeguardingReport;
import ticketday.wallets.model.TotalHeld;
import ticketday.wallets.repository.WalletRepository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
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
            // REPEATABLE READ: only committed data, and one snapshot for all the report's reads, so the total
            // and the wallets listed agree
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                // the time stamp comes with the total, from the statement that takes the snapshot
                final TotalHeld totalHeld = walletRepository.totalHeld(connection);
                final Map<Long, Long> balances = walletRepository.balances(connection);
                connection.commit();
                return new SafeguardingReport(totalHeld.asOf(), totalHeld.cents(), balances);
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("safeguarding report failed", e);
        }
    }
}
