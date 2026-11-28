package ticketday.partnerimport.service;

import ticketday.partnerimport.model.PartnerFile;
import ticketday.partnerimport.model.PartnerTicket;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Imports a retail partner's ticket file into the ticket table, with the partner as the sales channel.
 */
@Service
public class PartnerTicketImportService {

    private static final String INSERT_TICKET = """
            INSERT INTO ticket (draw_id, sales_channel, channel_ref, numbers, stake_cents, sold_at)
            VALUES (?, ?, ?, ?, ?, ?)""";

    // A ticket already stored under the same (sales_channel, channel_ref) is left as it is, so a file
    // can be imported again after a failure. Not INSERT IGNORE: it also turns data errors into
    // warnings, and would store a ticket with its numbers silently cut to fit the column.
    private static final String INSERT_TICKET_IF_NEW = INSERT_TICKET + """

            ON DUPLICATE KEY UPDATE channel_ref = channel_ref""";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public PartnerTicketImportService(JdbcTemplate jdbcTemplate, TransactionTemplate transactionTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Step 1: one INSERT per ticket, each committed on its own.
     *
     * @see JdbcTemplate#update(String, Object...)
     */
    public void importOneByOne(PartnerFile file) {
        for (PartnerTicket ticket : file.tickets()) {
            insertOne(file, ticket);
        }
    }

    /**
     * Step 2: one INSERT per ticket, all in one transaction.
     *
     * @see TransactionTemplate#executeWithoutResult(java.util.function.Consumer)
     */
    public void importInOneTransaction(PartnerFile file) {
        transactionTemplate.executeWithoutResult(status -> importOneByOne(file));
    }

    /**
     * Steps 3 and 4: JDBC batches of batchSize, all in one transaction.
     *
     * @see JdbcTemplate#batchUpdate(String, java.util.Collection, int,
     * org.springframework.jdbc.core.ParameterizedPreparedStatementSetter)
     */
    public void importInBatches(PartnerFile file, int batchSize) {
        transactionTemplate.executeWithoutResult(status ->
                insertInBatches(INSERT_TICKET, file, file.tickets(), batchSize));
    }

    /**
     * Step 5: one transaction per chunk of chunkSize tickets; importing a file again is safe.
     * Look at the unique key {@code uk_ticket_channel_ref} in the V1 migration of the database module.
     */
    public void importInChunks(PartnerFile file, int chunkSize) {
        for (List<PartnerTicket> chunk : chunksOf(file.tickets(), chunkSize)) {
            // the chunk is the transaction; sent as one batch, it is also one round trip
            transactionTemplate.executeWithoutResult(status ->
                    insertInBatches(INSERT_TICKET_IF_NEW, file, chunk, chunkSize));
        }
    }

    private void insertOne(PartnerFile file, PartnerTicket ticket) {
        jdbcTemplate.update(INSERT_TICKET,
                file.drawId(), file.partner(), ticket.partnerRef(), ticket.numbers(), ticket.stakeCents(),
                soldAtUtc(ticket));
    }

    private void insertInBatches(String sql, PartnerFile file, List<PartnerTicket> tickets, int batchSize) {
        jdbcTemplate.batchUpdate(sql, tickets, batchSize, (ps, ticket) -> {
            ps.setLong(1, file.drawId());
            ps.setString(2, file.partner());
            ps.setString(3, ticket.partnerRef());
            ps.setString(4, ticket.numbers());
            ps.setLong(5, ticket.stakeCents());
            ps.setObject(6, soldAtUtc(ticket));
        });
    }

    /** sold_at is a DATETIME, which has no time zone: tickets are stored in UTC. */
    private static LocalDateTime soldAtUtc(PartnerTicket ticket) {
        return LocalDateTime.ofInstant(ticket.soldAt(), ZoneOffset.UTC);
    }

    private static List<List<PartnerTicket>> chunksOf(List<PartnerTicket> tickets, int chunkSize) {
        return IntStream.range(0, (tickets.size() + chunkSize - 1) / chunkSize)
                .mapToObj(i -> tickets.subList(i * chunkSize, Math.min((i + 1) * chunkSize, tickets.size())))
                .toList();
    }
}
