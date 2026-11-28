package ticketday.partnerimport;

import java.util.List;

/** A retail partner's nightly file: every ticket its kiosks sold for one draw. */
public record PartnerFile(String partner, long drawId, List<PartnerTicket> tickets) {
}
