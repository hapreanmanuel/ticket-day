package ticketday.partnerimport;

import ticketday.partnerimport.model.PartnerFile;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.TicketDayDatabase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Step2OneTransactionTest extends PartnerImportTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "");
    }

    @Test
    void theWholeFileIsOneTransaction() {
        // Given - a file of 2,000 tickets
        final PartnerFile file = partnerFile(2_000);

        // When - it is imported in one transaction
        final Measurement measured = measure("step 2, one transaction",
                () -> partnerTicketImportService.importInOneTransaction(file));

        // Then - still one INSERT per ticket, but a single transaction; the flushes aren't asserted:
        // compare them with step 1, and see the README
        assertEquals(2_000, ticketCount());
        assertEquals(2_000, measured.inserts());
        assertEquals(1, measured.transactions());
    }

    @Test
    void oneBrokenTicketLosesTheWholeFile() {
        // Given - a file of 2,000 tickets, the 1,234th of which doesn't fit the table
        final PartnerFile file = withBrokenTicketAt(partnerFile(2_000), 1_234);

        // When - it is imported in one transaction
        assertThrows(DataAccessException.class, () -> partnerTicketImportService.importInOneTransaction(file));

        // Then - nothing was stored, not even the 1,233 good tickets before it
        assertEquals(0, ticketCount());
    }
}
