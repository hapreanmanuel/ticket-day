package ticketday.mytickets.model;

/** The header of the "My tickets" screen: how many tickets the player bought, and what they staked in all. */
public record PlayerTotals(
        long tickets,
        long stakeCents) {
}
