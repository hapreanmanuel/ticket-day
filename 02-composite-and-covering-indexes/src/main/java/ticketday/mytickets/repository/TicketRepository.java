package ticketday.mytickets.repository;

import ticketday.mytickets.model.PlayerTotals;
import ticketday.mytickets.model.TicketSummary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * The queries behind a player's "My tickets" screen in the app.
 */
@Repository
public class TicketRepository {

    private final JdbcClient jdbcClient;

    public TicketRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Steps 1 and 3: the player's newest tickets, newest first. Tickets bought together share their
     * sold_at; among those, the higher ticket id comes first.
     *
     * @see JdbcClient#sql(String)
     * @see JdbcClient.StatementSpec#query(Class)
     */
    public List<TicketSummary> latest(long playerId, int limit) {
        throw new UnsupportedOperationException("Step 1");
    }

    /**
     * Step 3: the same ticket list in the receipt view's order. Purchases still come newest first, but the
     * tickets of one purchase appear in the order the player filled them in: the lower ticket id
     * first.
     */
    public List<TicketSummary> latestInPurchaseOrder(long playerId, int limit) {
        throw new UnsupportedOperationException("Step 3");
    }

    /**
     * Step 4: how many tickets the player bought, and their total stake; zero for both when they
     * have none.
     *
     * @see JdbcClient.MappedQuerySpec#single()
     */
    public PlayerTotals totals(long playerId) {
        throw new UnsupportedOperationException("Step 4");
    }
}
