package ticketday.wallets.repository;

import org.springframework.stereotype.Repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** The settlement's reads and writes on a draw's tickets, on the caller's connection, in the caller's transaction. */
@Repository
public class TicketRepository {

    /** Step 3: how many of the draw's tickets carry the winning numbers. */
    public long countWinning(Connection connection, long drawId, String winningNumbers) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT COUNT(*) FROM ticket WHERE draw_id = ? AND numbers = ?")) {
            select.setLong(1, drawId);
            select.setString(2, winningNumbers);
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        }
    }

    /** Records the prize on every one of the draw's tickets that carries the winning numbers. */
    public int awardPrize(Connection connection, long drawId, String winningNumbers, long prizeCents)
            throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE ticket SET prize_cents = ? WHERE draw_id = ? AND numbers = ?")) {
            update.setLong(1, prizeCents);
            update.setLong(2, drawId);
            update.setString(3, winningNumbers);
            return update.executeUpdate();
        }
    }
}
