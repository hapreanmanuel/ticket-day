package ticketday.wallets.repository;

import org.springframework.stereotype.Repository;
import ticketday.wallets.model.TotalHeld;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** Players' wallets, in cents. Each method runs on the caller's connection, in the caller's transaction. */
@Repository
public class WalletRepository {

    /** Step 2: the database's clock, to the millisecond. Reads no table. */
    public LocalDateTime now(Connection connection) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT NOW(3)");
             ResultSet row = select.executeQuery()) {
            row.next();
            return row.getObject(1, LocalDateTime.class);
        }
    }

    /**
     * The total held, with the time read in the same statement: the first statement of a REPEATABLE READ
     * transaction that reads a table takes the snapshot, so the time and the snapshot are the same moment.
     */
    public TotalHeld totalHeld(Connection connection) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT COALESCE(SUM(balance_cents), 0), NOW(3) FROM wallet");
             ResultSet row = select.executeQuery()) {
            row.next();
            return new TotalHeld(row.getLong(1), row.getObject(2, LocalDateTime.class));
        }
    }

    public Map<Long, Long> balances(Connection connection) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT player_id, balance_cents FROM wallet ORDER BY player_id");
             ResultSet rows = select.executeQuery()) {
            final Map<Long, Long> balances = new LinkedHashMap<>();
            while (rows.next()) {
                balances.put(rows.getLong(1), rows.getLong(2));
            }
            return balances;
        }
    }

    /**
     * Step 4: takes the amount out of the wallet if the balance covers it, in one statement: the UPDATE
     * checks the current row, so no other withdrawal can slip in between check and write. Returns the
     * number of rows changed, 0 when the balance didn't cover it.
     */
    public int withdraw(Connection connection, long playerId, long amountCents) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE wallet SET balance_cents = balance_cents - ? WHERE player_id = ? AND balance_cents >= ?")) {
            update.setLong(1, amountCents);
            update.setLong(2, playerId);
            update.setLong(3, amountCents);
            return update.executeUpdate();
        }
    }
}
