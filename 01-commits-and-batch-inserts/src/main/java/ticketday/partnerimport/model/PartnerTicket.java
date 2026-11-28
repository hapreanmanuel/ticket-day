package ticketday.partnerimport.model;

import java.time.Instant;

/** One line of a partner's file: a ticket a kiosk sold, under the partner's own reference. */
public record PartnerTicket(String partnerRef, String numbers, long stakeCents, Instant soldAt) {
}
