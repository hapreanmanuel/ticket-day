package ticketday.partnerimport;

import ticketday.partnerimport.model.PartnerFile;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.TicketDayDatabase;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Step3BatchesTest extends PartnerImportTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "");
    }

    @Test
    void aJdbcBatchStillReachesTheServerAsOneInsertPerTicket() {
        // Given - a file of 2,000 tickets
        final PartnerFile file = partnerFile(2_000);

        // When - it is imported in JDBC batches of 500, in one transaction
        final Measurement measured = measure("step 3, JDBC batches",
                () -> partnerTicketImportService.importInBatches(file, 500));

        // Then - all stored in a single transaction, and the server still executed 2,000 separate INSERTs
        assertEquals(2_000, ticketCount());
        assertEquals(1, measured.transactions());
        assertEquals(2_000, measured.inserts());
    }
}
