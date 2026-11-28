package ticketday.mytickets.tooling;

/**
 * Exercise tooling, not app code: the indexes the steps try, each as the statement that creates it.
 * The tests create them on a ticket table that has only the indexes from the migrations. In a real
 * system, the chosen index would be a new schema migration.
 */
public final class MyTicketsIndexes {

    private MyTicketsIndexes() {
    }

    /**
     * Step 3: an index that finds a player's newest tickets without sorting them.
     *
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/multiple-column-indexes.html">Multiple-column indexes</a>
     */
    public static String latestFirst() {
        throw new UnsupportedOperationException("Step 3");
    }

    /**
     * Step 3: an index that serves the receipt view's order without sorting. An index can be read
     * backwards, but only all of its columns at once.
     *
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/descending-indexes.html">Descending indexes</a>
     */
    public static String purchaseOrder() {
        throw new UnsupportedOperationException("Step 3");
    }

    /**
     * Step 4: one index that serves the ticket list and also answers the totals on its own.
     *
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-index-types.html">Clustered and secondary indexes</a>
     */
    public static String listAndTotals() {
        throw new UnsupportedOperationException("Step 4");
    }
}
