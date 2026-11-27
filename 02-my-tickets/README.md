# My tickets

**"My tickets" takes seconds to open for the players who play the most.**

## Scope

- **Topics:** InnoDB's clustered index, secondary index lookups that go back to the primary key,
  the column order of a composite index, covering indexes, `EXPLAIN ANALYZE`, statement digests
  in `performance_schema`
- **Tools:** MySQL (Testcontainers), Spring Boot, `JdbcClient`, JUnit 5, `performance_schema`,
  server status counters
- **Not covered:** paging past the first page (scenario 04), indexes the optimizer ignores
  (scenario 05), full-text search

## The problem

Players buy tickets in the app, often several at once: a system bet or a ticket for every draw of
the month. The "My tickets" page shows a player's 20 newest tickets, newest first, with a header:
how many tickets they've bought, and what they've staked in all.

When the page was built, the ticket table got an index on `player_id`, and the page was fast.
Five years later, most players have a few dozen tickets and the page still opens at once. But the
most loyal players, the ones with tens of thousands of tickets, wait seconds for it, and on draw
day, when they all check their tickets, the database's CPU climbs. The index is there, and
`EXPLAIN` says it's used.

## What you write

The app's code is in `ticketday.mytickets`:

- `MyTickets`: the page's two queries, with `JdbcClient`.

The scenario's tooling, which a real app wouldn't contain, is in `ticketday.mytickets.tooling`:

- `StatementDigests`: a query on `performance_schema` that finds the statements costing the most
  in total time. In a real system, monitoring runs it.
- `MyTicketsIndexes`: the indexes you try, each as its `CREATE INDEX` statement. The tests create
  them, one step at a time, on a table that has only the indexes from the migrations. In a real
  system, the index you choose becomes a migration.

Each method's stub throws until you write it. The schema is given
(`database/src/main/resources/db/migration`; `V2` adds the players), and the tests are given: one
test class per step.

## How the tests measure

Before the first test, the test base fills the tables with five years of sales, generated inside
the server in about 15 seconds: 520 draws, 50,000 players, and a million tickets, bought 5 at a
time. Player 1 is the heavy player, with 20,000 tickets spread over the five years. Player 7 has
20 tickets, about what most players have. Ticket ids follow the order of sale.

Each measured test runs one statement and reads what the server did for it:

- **Rows examined, sent and sorted**, and whether it scanned a whole table or index, from
  `performance_schema.events_statements_history`. `performance_schema` is MySQL's built-in
  instrumentation, a schema of in-memory tables the server fills as it works; this table keeps the
  last 10 statements of every connection, with what each one cost. Rows examined against rows sent
  is the first ratio to look at: a page of 20 that examines 20,000 rows does a thousand times the
  work it shows.
- **Page reads**, from the status counter `Innodb_buffer_pool_read_requests`. InnoDB stores
  everything in 16 KB pages, and keeps the pages it uses in memory, in the **buffer pool**. The
  counter counts every time a page is read from the buffer pool, whether or not it had to come
  from disk first. Here the whole table fits in memory, so no read waits for the disk, but each
  one still costs CPU, and on a real server with a table larger than memory, some of them are disk
  reads.
- **The plan**, from `EXPLAIN ANALYZE`. `EXPLAIN` shows how the optimizer plans to run a statement.
  `EXPLAIN FORMAT=TREE` shows the plan as a tree of steps, read from the innermost line outwards.
  `EXPLAIN ANALYZE` runs the statement and adds what each step really did: its time and how many
  rows it produced. The tests print the analyzed plan and check the tree.

The counters and the statement history are server-wide, so the tests run one at a time on a
container of their own, as in scenario 01.

## Steps

The steps follow one investigation, each building on the last:

1. **See the cost:** the page reads every ticket a player has to show 20, because of how InnoDB
   stores rows and what a secondary index holds.
2. **Find it as you would in production:** without knowing the query, rank the server's statements
   by the time they waste, and pick the page's statement out of the traffic.
3. **Fix the order:** a composite index with the right column order, and the right direction for
   each column, lets the server jump to the player's newest tickets and stop after 20, with no
   sort; and the optimizer decides per query whether to use it.
4. **Remove the lookups:** a covering index answers the header's count and total without touching
   the table, and keeps step 3's order.
5. **Prove it:** the same traffic, the same digest table, before and after.

### 1. The page as it is

*Lesson:* InnoDB stores a table as a B-tree ordered by its primary key, with the rows in its leaf
pages: the **clustered index**. A **secondary index**, like the one on `player_id`, holds its
columns and the primary key, nothing else. So every ticket it finds means a second search, down
the clustered index, to fetch the row. The page needs the 20 newest tickets, but the index isn't
ordered by time, so the server fetches all of the player's tickets and sorts them (a **filesort**,
MySQL's name for any sort the index doesn't do for it, in memory or on disk).

*Predict:* for the typical player and for the heavy one, how many rows examined for a page of 20?
How many page reads for the heavy player?

*Look at:* `Step1ThePageAsItIsTest`, and `JdbcClient.sql(...).param(...).query(TicketSummary.class)`
for the query. Tickets bought together share their `sold_at`: the first test checks that the
order is still exact. In the plan, find the `Sort` line and the rows the index lookup returned.

### 2. Find it in the digests

*Lesson:* on a real server you don't know which statement to look at. `performance_schema` groups
every statement by its **digest**, its text with the literals replaced by `?`, and sums up what
all its executions cost. Rank by total time to see where the server's time goes; then look at rows
examined per row sent to see whether that time is wasted. The statement worth fixing first is the
costliest one that reads far more rows than it returns, and it's rarely the one that runs most
often.

*Predict:* the test runs 300 ticket detail views, 100 typical pages and 5 heavy pages. Which
statement uses the most time? How many digests do the 105 pages make? In the second test, a
backoffice export reads and sends 300,000 tickets five times: it tops the list by time. Why isn't
it the one to fix?

*Look at:* the table `performance_schema.events_statements_summary_by_digest`, one row per
statement shape. `DigestSummary`'s Javadoc maps each of its fields to a column (`COUNT_STAR` is the
execution count; `SUM_TIMER_WAIT` is in picoseconds); alias the columns to those names and
`JdbcClient` maps the rows. Keep this schema's statements only (`SCHEMA_NAME`). Rank by what costs,
not by what runs often: try ordering by `COUNT_STAR` and see the test fail. Then write
`worthFixing`: the tests print rows examined per row sent next to each statement, which is the
number your choice should rest on.

### 3. Column order

*Lesson:* a composite index is sorted by its first column, then by the second within each value of
the first, and so on. An index on `(player_id, sold_at)` puts each player's tickets next to each
other in time order, so the server can jump to the player's newest ticket and read 20 entries
backwards. Because the primary key follows the index's own columns, the entries are really in
`(player_id, sold_at, ticket_id)` order, and the tie-break comes free.

An index can be read backwards, but only all of its columns at once. A page that orders one column
newest first and the next one lowest first can't be served by reading the same index either way:
each column's direction in the index has to match the order the query asks for. MySQL 8.0 stores
a column in descending order when the index says `DESC`.

The receipt view needs exactly that: newest purchase first, and the tickets of one purchase in the
order the player filled them in.

*Predict:* rows examined and rows sorted for the heavy player with your page index. Does the same
index serve the receipt view? With the page's two columns the other way round, `(sold_at,
player_id)`, does the server treat the heavy player and a typical one the same way?

*Look at:* `Step3ColumnOrderTest`. You write `latestInPurchaseOrder` and its index in
`MyTicketsIndexes`; mind where InnoDB puts the primary key, and in which direction. The last test
loads both players' pages with the reversed index and leaves its *Then* to you: write what you
expect as assertions before you run it. In the plans, compare `Index lookup ... (reverse)` with
`Index scan ... (reverse)` under a `Filter`: a lookup jumps to a value, a scan walks the index from
one end. The optimizer chooses a plan for each statement from statistics about the value it's
given, so two players can get two different plans from the same query.

### 4. A covering index

*Lesson:* when every column a query needs is in the index, the server never goes back to the
clustered index: the index **covers** the query. That matters little for a page of 20, and a lot
for the header, which reads all 20,000 of the heavy player's tickets to count them and add up
their stakes.

*Predict:* page reads for the heavy player's totals, with step 3's index and with one that also
holds `stake_cents`. Where in the index does `stake_cents` go, so that the page still needs no
sort?

*Look at:* `Step4CoveringIndexTest`, `JdbcClient...query(PlayerTotals.class).single()`. The plan
says `Covering index lookup` when the index covers the query; the classic `EXPLAIN` shows it as
`Using index` in its `Extra` column. The last test fails for one of the obvious answers: read its
plan, then remember where InnoDB puts the primary key in a secondary index.

### 5. Proof

*Lesson:* prove the fix where you found the problem, and measure what the player waits for. The
same traffic, run again with the index, should show the page's statement collapse in the same
digest table step 2 used to find it.

*Predict:* with step 4's index, the 105 pages' rows examined and total time in the digests, and
where the page's statement now ranks. How much faster does the heavy player's page and header load,
with the whole table in memory? Would the gap grow or shrink if the table didn't fit in memory?

*Look at:* the two digest tables and the times `Step5PageTimeTest` prints. It uses your `top` from
step 2 and your index from step 4; there's nothing new to write.

## Investigation path

A page or endpoint that is slow for some users and fast for others:

- **What varies:** the users it's slow for have more rows. A cost that grows with a user's data,
  for a page that shows a fixed amount of it, means the query reads all of it.
- **Statement digests:** `events_statements_summary_by_digest`, or the `sys` schema's views over
  it (`sys.statement_analysis`, `sys.statements_with_full_table_scans`), rank statements by total
  time. The slow query log (`slow_query_log`, `long_query_time`) records single slow executions;
  it's off by default.
- **Rows examined against rows sent:** in the digest table, the statement history, or the slow
  log. A large ratio is wasted work.
- **The plan:** `EXPLAIN ANALYZE` for where the rows and the time go. Look for `Sort` above an
  index lookup, a `Filter` above an index scan, and lookups that aren't `Covering`.
- **The index's columns:** equality columns first, then the column the query sorts or ranges on,
  then the columns it only reads. The primary key is already at the end.

Related scenarios: 03 (the primary key's order, and its size in every secondary index), 04 (paging
past the first page), 05 (indexes the optimizer ignores), 08 (an `UPDATE` locks every row its
index makes it read).
