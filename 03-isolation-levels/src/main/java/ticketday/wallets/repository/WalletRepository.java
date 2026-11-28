package ticketday.wallets.repository;

import org.springframework.stereotype.Repository;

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

    public long totalHeld(Connection connection) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT COALESCE(SUM(balance_cents), 0) FROM wallet");
             ResultSet row = select.executeQuery()) {
            row.next();
            return row.getLong(1);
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

    /** Step 4: the player's balance. */
    public long balance(Connection connection, long playerId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT balance_cents FROM wallet WHERE player_id = ?")) {
            select.setLong(1, playerId);
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        }
    }

    public void setBalance(Connection connection, long playerId, long balanceCents) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE wallet SET balance_cents = ? WHERE player_id = ?")) {
            update.setLong(1, balanceCents);
            update.setLong(2, playerId);
            update.executeUpdate();
        }
    }
}
