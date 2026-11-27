package ticketday.mytickets;

/** The header of the "My tickets" page: how many tickets the player bought, and what they staked in all. */
public record PlayerTotals(long tickets, long stakeCents) {
}
