# Where the row lives

Background for "My tickets": how engines store a table and its indexes, what an index lookup
really costs in each design, and why a view or an ORM can quietly undo a covering index.

## B-trees and pages

Every engine here stores indexes as B-trees: a tree of fixed-size pages (16 KB in InnoDB, 8 KB in
PostgreSQL and SQL Server, usually 8 KB in Oracle). The root and inner pages hold keys that point
to the pages below; the leaf pages hold the entries in key order, linked to their neighbours, so a
range is read by finding its first entry and walking along the leaves. With hundreds of keys per
page, a tree stays shallow: in this scenario, a primary key lookup on a million tickets reads 3
pages, root to leaf.

A lookup is therefore cheap, and what makes a query expensive is how many lookups it does and how
many leaf entries it walks. That is the cost the tests count.

## Clustered tables and heap tables

The real difference between engines is where the row itself lives.

**Clustered (InnoDB).** The table *is* a B-tree on the primary key, and its leaf pages hold the
whole rows. A secondary index holds its own columns plus the primary key, and finding a row through
it means two descents: down the secondary index to get the primary key, then down the clustered
index to get the row. In this scenario that comes to about 4 page reads per ticket: the totals
without a covering index read 81,513 pages for 20,000 tickets.

**Heap (PostgreSQL, Oracle by default, SQL Server without a clustered index).** Rows go wherever
the table has room, in no particular order. Every index, the primary key's included, points at the
row's physical address: PostgreSQL's `ctid` (page number and slot, such as `(0,5)`), Oracle's
`ROWID`, SQL Server's RID. Finding a row through any index is one descent plus one heap page read.

What each design makes cheap:

| | Clustered (InnoDB) | Heap (PostgreSQL) |
|---|---|---|
| Lookup by primary key | one descent, the row is in the leaf | index descent plus a heap read |
| Lookup by secondary index | two descents | index descent plus a heap read |
| Range on the primary key | rows are adjacent on disk | rows can be anywhere |
| Row grows or moves | secondary indexes don't change | the address changes: every index needs a new entry |
| Size of every secondary index | grows with the primary key's size | fixed-size address |

The last two rows are the tradeoff Uber described in 2016 when it moved from PostgreSQL to MySQL.
PostgreSQL's indexes all point at on-disk tuple offsets, so an update that writes a new row version
must add entries to every index, even those whose columns didn't change; Uber called it write
amplification, made worse because the WAL carrying those index changes is also what replicas
apply. InnoDB's secondary indexes point at the primary key, so an update touches only the indexes
whose columns change. The post also grants the price: a secondary lookup in InnoDB searches two
indexes. PostgreSQL's HOT updates (heap-only tuples) avoid the extra index entries when no indexed
column changes and the new version fits on the same page.
([Why Uber Engineering Switched from Postgres to MySQL](https://www.uber.com/blog/postgres-to-mysql-migration/), 2016)

Run in PostgreSQL 17 on the same ticket data, an update moved ticket 5 from `ctid` `(0,5)` to
`(8333,41)`, a new address on another page.

Oracle has both designs: heap tables by default, and **index-organized tables** (IOTs), which are
clustered like InnoDB. SQL Server's clustered index is the same idea as InnoDB's, and its
nonclustered indexes on a clustered table hold the clustering key, as InnoDB's do.

## The primary key inside every secondary index

Since an InnoDB secondary index holds the primary key, three things follow, all visible in this
scenario:

- **The id is free.** An index on `(player_id, sold_at)` is really `(player_id, sold_at,
  ticket_id)`. A query for only `ticket_id` and `sold_at` is covered by it, and `ORDER BY sold_at
  DESC, ticket_id DESC` needs no sort. InnoDB's own statistics show it: in
  `mysql.innodb_index_stats`, the one-column index on `player_id` reports `n_diff_pfx02`, the
  distinct values of `(player_id, ticket_id)`.
- **It sits at the end.** Add a column after `sold_at`, and the primary key now comes after that
  column. `(player_id, sold_at, stake_cents)` covers the totals, but its entries are ordered by
  `stake_cents` before `ticket_id`, and the ticket list's sort comes back: 20,020 rows examined instead of
  20. Naming `ticket_id` yourself, as `(player_id, sold_at, ticket_id, stake_cents)`, puts it where
  the ticket list needs it, and InnoDB doesn't store it a second time: here both
  `(player_id, sold_at)` and `(player_id, sold_at, ticket_id)` take 32.6 MB.
- **A wide primary key widens everything.** Every secondary index carries a copy of it. A 16-byte
  UUID (or a 36-character one stored as text) instead of an 8-byte `BIGINT` makes every secondary
  index bigger, and scenario ordered-vs-random-keys adds what a random key does to inserts.
  ([MySQL: clustered and secondary indexes](https://dev.mysql.com/doc/refman/8.4/en/innodb-index-types.html))

## Covering indexes in each engine

| | MySQL (InnoDB) | PostgreSQL | Oracle | SQL Server |
|---|---|---|---|---|
| The plan says | `Covering index lookup` (TREE), `Using index` (classic `EXPLAIN`) | `Index Only Scan` | index access with no `TABLE ACCESS BY INDEX ROWID` step | no `Key Lookup` operator |
| Going back for the row | a clustered index lookup, invisible in the plan unless it's missing | a heap fetch, counted as `Heap Fetches` | `TABLE ACCESS BY INDEX ROWID` | `Key Lookup` (or `RID Lookup` on a heap) |
| Columns carried but not sorted on | no syntax; add them as key columns | `INCLUDE (...)`, since version 11 | no syntax; add them as key columns | `INCLUDE (...)` |

The terms:

- **Key column:** a column the index is sorted by. A column in `INCLUDE` is stored in the leaf
  entries only, so it can cover a query but can't be searched or sorted on. MySQL rejects the
  `INCLUDE` syntax; here, `stake_cents` has to be a key column.
- **Key Lookup:** SQL Server's plan operator for going from a nonclustered index to the clustered
  index for the rest of the row. It's the step InnoDB takes for every non-covering index entry,
  and the most common thing SQL Server tuning removes with `INCLUDE`.
- **Visibility map:** PostgreSQL keeps old row versions in the heap, and the index doesn't know
  which versions a transaction may see. An index-only scan can skip the heap only for pages the
  visibility map marks as all-visible, which `VACUUM` sets.

The visibility map makes PostgreSQL's covering index depend on maintenance. On the same ticket
data in PostgreSQL 17, with an index on `(player_id, sold_at) INCLUDE (stake_cents)`:

- right after loading, before any `VACUUM`, the planner didn't choose an index-only scan for the
  totals at all: it read 4,148 heap pages through a bitmap scan;
- after `VACUUM`: `Index Only Scan`, `Heap Fetches: 0`, 102 pages;
- after updating 4,000 of the player's tickets: still `Index Only Scan`, but `Heap Fetches:
  24000` and 8,200 pages, until the next `VACUUM` brought it back to 0.

InnoDB has no such maintenance dependency: a covering lookup goes back to the clustered index
only when the secondary index page was changed by a transaction newer than
the reader's snapshot, or when the entry is marked deleted.
([PostgreSQL: index-only scans](https://www.postgresql.org/docs/17/indexes-index-only-scans.html),
[MySQL: InnoDB multi-versioning](https://dev.mysql.com/doc/refman/8.4/en/innodb-multi-versioning.html),
[SQL Server: indexes with included columns](https://learn.microsoft.com/en-us/sql/relational-databases/indexes/create-indexes-with-included-columns))

## Composite index order

The rules are the same in every engine, because they follow from the sort order of the B-tree:

- **Equality columns first.** With `player_id` first, a player's entries are adjacent, and the
  server jumps to them.
- **Then the column the query sorts on, or the one it ranges over.** Within one player, entries
  are in `sold_at` order, so the newest 20 are the last 20 entries, read backwards. A range
  (`sold_at > ?`) on the second column still seeks; any column after a range can only filter, not
  seek or order.
- **Then the columns the query only reads,** to cover it.
- **Mixed directions need a matching index.** `ORDER BY sold_at DESC, ticket_id ASC` on
  `(player_id, sold_at)` brings the sort back. MySQL 8.0 and later store real descending index
  columns (`sold_at DESC`), so an index can match a mixed order; reading a whole index backwards
  needs nothing special (`Backward index scan` in `EXPLAIN`).

With the columns the other way round, `(sold_at, player_id)`, the index can't jump to a player. In
this scenario MySQL still chose it for the heavy player and read the whole index from the newest
end, filtering: 1,000 entries for 20 tickets, cheap only because one purchase in 50 is theirs. For
a typical player it fell back to the index on `player_id`. The plan for one digest can differ from
one parameter value to the next, which is why a test with a typical user can hide what a heavy
user gets.

Discord met the same index shape at scale: messages in MongoDB with one compound index on
`(channel_id, created_at)`, read newest first per channel. Around November 2015, at 100 million
messages, the data and the index stopped fitting in RAM and latencies became unpredictable. The
move to Cassandra kept the same idea as the storage layout itself: the primary key became
`((channel_id, bucket), message_id)`, with buckets of about ten days, so a channel's recent
messages sit together on disk, the way InnoDB clusters a table on its primary key.
([How Discord Stores Billions of Messages](https://discord.com/blog/how-discord-stores-billions-of-messages), 2017)

## Wide views and selected columns

A view is a stored query. For a simple view, MySQL merges the view's text into the outer query
(the `MERGE` algorithm), so `SELECT ticket_id, sold_at FROM player_ticket` reads only the columns
it names. It's tempting to conclude that a wide view costs nothing when you select a few of its
columns. Two things break that:

- **Joins in the view still run.** MySQL has no join elimination. Through a view that joins
  `ticket` to `draw` and `player`, the heavy player's totals examined 60,000 rows instead of 20,000
  and read 81,128 pages instead of about 200, though they use no column from `draw` or `player`.
- **The join needs a column the index doesn't have.** Joining `draw` needs `ticket.draw_id`, so
  the covering index no longer covers, and every ticket goes back to the clustered index again.

Engines differ here:

- **PostgreSQL** removes a `LEFT JOIN` when no column of the joined table is used and the join is
  on a unique key: the joined row can't change the result. Run on PostgreSQL 17, a view with
  `LEFT JOIN`s to `draw` and `player` planned as a scan of `ticket` alone. It keeps an inner join,
  which could drop rows.
- **MySQL** keeps every join. One partial exception showed up here: when the join is on a value
  that is constant in the query (`player_id = 1`), MySQL reads the `player` row once while
  planning (`Constant row from p` in the plan), but still reads it.

The same trap without a view: an ORM that loads whole entities selects every column, so no
secondary index covers its queries. When a list screen needs four columns, a projection (a DTO or
an interface projection in Spring Data, a constructor expression in JPQL) selects four columns,
and an index can cover it.

## Finding the statement

Each engine groups statements by their shape and keeps totals:

| | MySQL | PostgreSQL | Oracle | SQL Server |
|---|---|---|---|---|
| Totals per statement shape | `performance_schema.events_statements_summary_by_digest` | `pg_stat_statements` (an extension) | `V$SQL`, and AWR's "SQL ordered by" sections | Query Store, `sys.dm_exec_query_stats` |
| One slow execution | slow query log | `log_min_duration_statement` | SQL Monitor | Extended Events |
| The plan with real numbers | `EXPLAIN ANALYZE` | `EXPLAIN (ANALYZE, BUFFERS)` | `DBMS_XPLAN.DISPLAY_CURSOR` with `ALLSTATS LAST` | actual execution plan |

MySQL's digest replaces literals with `?` and collapses lists: `IN (1, 2, 3)` and `IN (1, 2, 3,
4, 5)` both become `IN (...)`, one digest. Its text is cut at 1,024 bytes by default
(`performance_schema_max_digest_length`), so two long statements that differ only near the end
share a digest.

## Key points

- InnoDB tables are clustered on the primary key; secondary indexes hold the primary key, so a
  lookup through them is two descents, and a covering index saves the second.
- The primary key sits at the end of every secondary index: free for covering and for tie-breaks,
  and in the way when you append columns after it.
- Column order: equality, then sort or range, then the columns only read.
- Find the statement by total cost in the digests, then read its plan; rows examined against rows
  sent tells you how much work is wasted.
- Heap tables (PostgreSQL, Oracle) point every index at a physical address: cheap secondary
  lookups, costlier updates. PostgreSQL's index-only scans depend on `VACUUM`.
