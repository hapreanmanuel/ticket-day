package ticketday.wallets.service;

import org.springframework.stereotype.Service;
import ticketday.wallets.repository.TicketRepository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * A draw's settlement: the prize pool is split equally among the winning tickets. Last-second sales
 * can still be committing tickets for the draw while it runs.
 */
@Service
public class SettlementService {

    private final DataSource dataSource;
    private final TicketRepository ticketRepository;

    public SettlementService(DataSource dataSource, TicketRepository ticketRepository) {
        this.dataSource = dataSource;
        this.ticketRepository = ticketRepository;
    }

    /**
     * Step 3: counts the winning tickets, splits the pool among them, and records each one's prize, in
     * one transaction at the server's default level, REPEATABLE READ. Returns how many tickets the pool
     * was split among. Keep the shape: the count in {@link TicketRepository#countWinning}, then the prizes.
     *
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-consistent-read.html">Consistent nonlocking reads</a>
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html">Locking reads</a>
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-locking.html#innodb-gap-locks">Gap locks</a>
     */
    public long settle(long drawId, String winningNumbers, long poolCents) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                final long winners = ticketRepository.countWinning(connection, drawId, winningNumbers);
                if (winners > 0) {
                    ticketRepository.awardPrize(connection, drawId, winningNumbers, poolCents / winners);
                }
                connection.commit();
                return winners;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("settlement failed for draw " + drawId, e);
        }
    }
}
