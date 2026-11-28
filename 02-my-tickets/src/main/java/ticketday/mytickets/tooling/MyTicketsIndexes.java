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
        return "CREATE INDEX ix_player_sold_at ON ticket (player_id, sold_at)";
    }

    /**
     * Step 3: an index that serves the receipt view's order without sorting. An index can be read
     * backwards, but only all of its columns at once.
     * The app has a second way to show the same tickets: the receipt view, which groups them by purchase,
     * the way a shop receipt lists what was bought together. It needs exactly that order: newest purchase first,
     * and within a purchase, the tickets in the order the player filled them in, which is the lower ticket id first.
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/descending-indexes.html">Descending indexes</a>
     */
    public static String purchaseOrder() {
        return "CREATE INDEX ix_player_sold_at_desc_ticket_id_asc ON ticket (player_id ASC, sold_at DESC, ticket_id ASC)";
    }

    /**
     * Step 4: one index that serves the ticket list and also answers the totals on its own.
     *
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/innodb-index-types.html">Clustered and secondary indexes</a>
     */
    public static String listAndTotals() {

        return "CREATE INDEX ix_list_and_totals ON ticket (player_id, sold_at DESC, ticket_id DESC, stake_cents)";

    }
}
