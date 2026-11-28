package ticketday.wallets;

import org.junit.jupiter.api.BeforeEach;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.TicketDayDatabase;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * What every step's test class shares: one draw with one winning ticket, two players with wallets, and
 * sessions. A session is one connection with an open transaction at one isolation level, standing for
 * the rest of the platform (a top-up, a payout, a sale) while the code under test runs.
 */
@SpringBootTest
abstract class IsolationTest {

    static final long DRAW_ID = 1;
    static final String WINNING_NUMBERS = "03 11 19 27 38 45";
    /** Holds 100.00 at the start of every test. */
    static final long PLAYER_WITH_MONEY = 1;
    static final long HUNDRED = 10_000;
    /** Holds nothing at the start of every test. */
    static final long PLAYER_WITHOUT_MONEY = 2;

    static final int READ_COMMITTED = Connection.TRANSACTION_READ_COMMITTED;

    private static final Map<Integer, String> LEVEL_NAMES = Map.of(
            Connection.TRANSACTION_READ_UNCOMMITTED, "READ UNCOMMITTED",
            READ_COMMITTED, "READ COMMITTED",
            Connection.TRANSACTION_REPEATABLE_READ, "REPEATABLE READ");

    final Logger log = LoggerFactory.getLogger(getClass());

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcClient jdbcClient;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "");
    }

    @BeforeEach
    void startWithTwoWalletsAndOneWinningTicket() {
        jdbcClient.sql("DELETE FROM ticket").update();
        jdbcClient.sql("DELETE FROM wallet").update();
        jdbcClient.sql("DELETE FROM player").update();
        jdbcClient.sql("DELETE FROM draw").update();
        jdbcClient.sql("""
                INSERT INTO draw (draw_id, game, draw_at, sales_close_at)
                VALUES (1, 'LOTTO_6_49', '2026-11-28 19:25:00', '2026-11-28 19:00:00')""").update();
        jdbcClient.sql("""
                INSERT INTO player (player_id, email, created_at) VALUES
                (1, 'player-1@example.test', '2026-01-01 00:00:00'),
                (2, 'player-2@example.test', '2026-01-01 00:00:00')""").update();
        jdbcClient.sql("INSERT INTO wallet (player_id, balance_cents) VALUES (1, 10000), (2, 0)").update();
        jdbcClient.sql("""
                INSERT INTO ticket (draw_id, player_id, sales_channel, channel_ref, numbers, stake_cents, sold_at)
                VALUES (1, 1, 'APP', 'SEED-1', :numbers, 120, '2026-11-28 18:00:00')""")
                .param("numbers", WINNING_NUMBERS)
                .update();
    }

    long balanceNow(long playerId) {
        return jdbcClient.sql("SELECT balance_cents FROM wallet WHERE player_id = :id")
                .param("id", playerId).query(Long.class).single();
    }

    /** Opens a session: its own connection, autocommit off, at the given isolation level. */
    Session session(String name, int isolationLevel) {
        return new Session(name, isolationLevel);
    }

    /**
     * One connection with an open transaction. Every statement logs what it did, so a test's output
     * reads as the interleaving it ran. commit() and rollback() end the transaction, and the next
     * statement starts a new one. A statement that waits for a lock gives up after one second.
     */
    final class Session implements AutoCloseable {

        private final String name;
        private final Connection connection;

        private Session(String name, int isolationLevel) {
            this.name = name + " (" + LEVEL_NAMES.get(isolationLevel) + ")";
            try {
                connection = dataSource.getConnection();
                connection.setAutoCommit(false);
                connection.setTransactionIsolation(isolationLevel);
                try (var statement = connection.createStatement()) {
                    statement.execute("SET SESSION innodb_lock_wait_timeout = 1");
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        void setBalance(long playerId, long balanceCents) {
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE wallet SET balance_cents = ? WHERE player_id = ?")) {
                update.setLong(1, balanceCents);
                update.setLong(2, playerId);
                update.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
            logLine("sets player " + playerId + "'s balance to " + money(balanceCents));
        }

        /** Sells a winning ticket for the draw, to player 1; false if it waited for a lock and gave up. */
        boolean tryInsertWinningTicket(String ref) {
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO ticket (draw_id, player_id, sales_channel, channel_ref, numbers, stake_cents, sold_at)
                    VALUES (?, 1, 'APP', ?, ?, 120, '2026-11-28 18:59:59')""")) {
                insert.setLong(1, DRAW_ID);
                insert.setString(2, ref);
                insert.setString(3, WINNING_NUMBERS);
                insert.executeUpdate();
                logLine("sells winning ticket " + ref);
                return true;
            } catch (SQLException e) {
                if (e.getErrorCode() == 1205) {
                    logLine("tries to sell winning ticket " + ref + ", waits for a lock, gives up after 1 s");
                    return false;
                }
                throw new IllegalStateException(e);
            }
        }

        /** The database's clock, to the millisecond, as this session reads it. */
        LocalDateTime databaseTime() {
            try (PreparedStatement select = connection.prepareStatement("SELECT NOW(3)");
                 ResultSet row = select.executeQuery()) {
                row.next();
                return row.getObject(1, LocalDateTime.class);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        void commit() {
            try {
                connection.commit();
                logLine("commits");
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        void rollback() {
            try {
                connection.rollback();
                logLine("rolls back");
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void close() {
            try {
                connection.rollback();
                // the connection goes back to the pool: the app's code mustn't inherit the short timeout
                try (var statement = connection.createStatement()) {
                    statement.execute("SET SESSION innodb_lock_wait_timeout = DEFAULT");
                }
                connection.close();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        private void logLine(String what) {
            log.info("{} {}", String.format("%-22s", name), what);
        }
    }

    static String money(long cents) {
        return String.format("%d.%02d", cents / 100, cents % 100);
    }
}
