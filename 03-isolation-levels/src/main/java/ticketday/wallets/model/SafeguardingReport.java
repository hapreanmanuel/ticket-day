package ticketday.wallets.model;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * The safeguarding report's figures: the money held for players as of a moment, as one total and wallet
 * by wallet. Finance signs the report only when the two agree.
 *
 * @param asOf           the moment the report claims to show, from the database's clock
 * @param totalHeldCents the sum of all wallets, in cents
 * @param balancesCents  each player's balance, in cents, by player id
 */
public record SafeguardingReport(
        LocalDateTime asOf,
        long totalHeldCents,
        Map<Long, Long> balancesCents) {

    public long sumOfBalances() {
        return balancesCents.values().stream().mapToLong(Long::longValue).sum();
    }
}
