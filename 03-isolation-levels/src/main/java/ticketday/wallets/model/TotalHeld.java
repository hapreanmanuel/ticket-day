package ticketday.wallets.model;

import java.time.LocalDateTime;

/**
 * The money held in all wallets, and the database's time of the statement that read it.
 *
 * @param cents the sum of all wallets, in cents
 * @param asOf  the time of the statement that summed them
 */
public record TotalHeld(
        long cents,
        LocalDateTime asOf) {
}
