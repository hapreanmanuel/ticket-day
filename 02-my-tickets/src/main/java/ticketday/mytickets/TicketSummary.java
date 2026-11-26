package ticketday.mytickets;

import java.time.LocalDateTime;

/** One line of a player's "My tickets" page. sold_at is a DATETIME, stored in UTC. */
public record TicketSummary(long ticketId, long drawId, String numbers, long stakeCents, LocalDateTime soldAt) {
}
