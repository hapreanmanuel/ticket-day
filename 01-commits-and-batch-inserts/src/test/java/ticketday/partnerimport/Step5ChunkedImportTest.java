package ticketday.partnerimport;

import ticketday.partnerimport.model.PartnerFile;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.TicketDayDatabase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Step5ChunkedImportTest extends PartnerImportTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "rewriteBatchedStatements=true");
    }

    @Test
    void aBrokenTicketKeepsTheChunksCommittedBeforeIt() {
        // Given - a file of 2,000 tickets, the 1,234th of which doesn't fit the table
        final PartnerFile file = withBrokenTicketAt(partnerFile(2_000), 1_234);

        // When - it is imported in chunks of 500, each its own transaction
        assertThrows(DataAccessException.class, () -> partnerTicketImportService.importInChunks(file, 500));

        // Then - the first two chunks stayed; the third, holding the broken ticket, rolled back
        assertEquals(1_000, ticketCount());
    }

    @Test
    void reImportingTheFixedFileCompletesItWithoutDuplicates() {
        // Given - an import that stopped at the broken ticket, after two chunks
        final PartnerFile fixedFile = partnerFile(2_000);
        assertThrows(DataAccessException.class,
                () -> partnerTicketImportService.importInChunks(withBrokenTicketAt(fixedFile, 1_234), 500));

        // When - the partner sends the fixed file, and the whole file is imported again
        final Measurement measured = measure("step 5, re-import after fix",
                () -> partnerTicketImportService.importInChunks(fixedFile, 500));

        // Then - every ticket is stored exactly once, and each chunk reached the server as one INSERT
        assertEquals(4, measured.inserts());
        assertEquals(2_000, ticketCount());
        assertEquals(2_000, distinctRefCount());
    }

    @Test
    void importingTheSameFileTwiceStoresItOnce() {
        // Given - a file of 2,000 tickets, already imported
        final PartnerFile file = partnerFile(2_000);
        partnerTicketImportService.importInChunks(file, 500);

        // When - the same file arrives again and is imported
        partnerTicketImportService.importInChunks(file, 500);

        // Then - still 2,000 tickets
        assertEquals(2_000, ticketCount());
    }
}
