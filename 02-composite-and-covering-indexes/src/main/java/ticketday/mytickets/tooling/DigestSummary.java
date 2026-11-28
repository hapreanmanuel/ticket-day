package ticketday.mytickets.tooling;

/**
 * Diagnostics: one statement shape, as performance_schema sums it up, every execution of it since
 * the table was emptied. The names are this record's own; each comes from a column of
 * {@code events_statements_summary_by_digest} under another name.
 *
 * @param digestText   {@code DIGEST_TEXT}: the statement with its literal values replaced by {@code ?}
 * @param executions   {@code COUNT_STAR}: how many times the statement ran
 * @param rowsExamined {@code SUM_ROWS_EXAMINED}
 * @param rowsSent     {@code SUM_ROWS_SENT}
 * @param totalMillis  {@code SUM_TIMER_WAIT}, which is in picoseconds, converted to milliseconds
 */
public record DigestSummary(
        String digestText,
        long executions,
        long rowsExamined,
        long rowsSent,
        long totalMillis) {

    /**
     * The time spent on rows that were examined and then thrown away: what fixing this statement could
     * give back. Zero for a statement that examined no rows. For a write it counts all of its time,
     * since writes send no rows; rank reads and writes separately in real tooling.
     */
    public double wastedMillis() {
        if (rowsExamined == 0) {
            return 0;
        }
        return totalMillis * (1 - (double) rowsSent / rowsExamined);
    }
}
