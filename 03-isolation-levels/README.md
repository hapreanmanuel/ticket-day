# Isolation levels

**After draw day, finance found a safeguarding report that counted money nobody held, a prize pool
paid out twice, and a withdrawal paid out twice.**

## Scope

- **Topics:** isolation levels, dirty reads, non-repeatable reads, phantom reads, InnoDB's
  snapshots (read views), locking reads, gap and next-key locks, lost updates
- **Tools:** MySQL (Testcontainers), Spring Boot, plain JDBC (`DataSource`, `Connection`,
  `PreparedStatement`), JUnit 5, Mockito spies through Spring (`@MockitoSpyBean`)
- **Not covered:** deadlocks in depth (gap-locks-and-deadlocks), optimistic locking with a version
  column, `SERIALIZABLE`

## The problem

On draw day everything runs at once, on the same rows: players top up their wallets and withdraw
money to their bank, last-second sales come in for the closing draw, the settlement splits the
draw's prize pool among the winning tickets, and finance runs the safeguarding report, the money
the broker holds for its players, which it has to keep apart from its own and report to the
regulator.

After one busy draw day, finance found four things that can't happen if every transaction ran
alone:

- a safeguarding report that counted a top-up that was later declined;
- a report whose total didn't match the wallets it listed, and whose figures were from after its
  own time stamp;
- a prize pool of 1000.00 that paid out 2000.00;
- a player who withdrew 80.00 twice from a wallet holding 100.00, with 20.00 still showing.

None of it is a bug in one statement. Each statement is correct on its own; the trouble is what
one transaction sees of another while both are running. That's what the isolation level decides,
along with the kind of read each statement does.

## Terms

- **Transaction:** statements that commit or roll back together. The code here runs with
  autocommit off, so a transaction lasts until `commit()` or `rollback()`.
- **Isolation level:** how much of other, concurrent transactions' work a transaction sees. The SQL
  standard defines four: `READ UNCOMMITTED`, `READ COMMITTED`, `REPEATABLE READ` (MySQL's
  default) and `SERIALIZABLE`. JDBC sets it per connection, with
  `Connection.setTransactionIsolation`, before the transaction starts.
- **Plain read:** an ordinary `SELECT`. In InnoDB it never waits for locks; it reads a version of
  each row that the isolation level allows.
- **Read view, or snapshot:** the record InnoDB keeps of which transactions had committed at a
  given moment. A plain read sees exactly the rows committed as of its read view.
- **Locking read:** `SELECT ... FOR SHARE` or `SELECT ... FOR UPDATE`. It reads the latest committed
  version of each row and locks it: a **shared** lock (`FOR SHARE`, others may share it) or an
  **exclusive** lock (`FOR UPDATE`, nobody else may lock the row until commit).
- **Current read:** what `UPDATE` and `DELETE` do: like a locking read, they work on the latest
  committed rows, never on the snapshot.
- **Gap lock, next-key lock:** a lock on the space between two index entries, so nothing can be
  inserted there; a next-key lock is a row lock plus the gap before it.

## What you write

The code under test, in `src/main`: services in `service`, repositories in `repository`, the
report's record in `model`. Every service runs its own transaction on a connection from the
`DataSource`, and passes the connection to a repository that runs the statements:

- `SafeguardingReportService` with `WalletRepository` (steps 1 and 2): the report.
- `SettlementService` with `TicketRepository` (step 3): the prize split.
- `PayoutService` with the same `WalletRepository` (step 4): the withdrawal.

Each is given working when nothing else runs at the same time. Each step's test shows what goes
wrong when something does.

## How the tests work

The tests stand for the rest of the platform with **sessions** (in `IsolationTest`): a session is
one connection with an open transaction at one isolation level, a top-up, a payout or a sale. To make
a session's work land at an exact moment inside the code under test, the tests wrap the real
repository in a Mockito spy with `@MockitoSpyBean`: Spring injects the spy in place of the
repository, every call still runs the real method, and the test adds work before or after one of
them, such as "right after the settlement counts the winners, a sale commits". The production code
has no hooks for it; this is how real test suites force a race to happen on cue.

Every session's statement logs itself, and the tests log what the code under test saw, for
example:

```
settlement: counts 1 winning ticket(s)
B (READ COMMITTED)     sells winning ticket SALE-LAST-SECOND
B (READ COMMITTED)     commits
settlement: split the pool 1 way(s), paid 2 ticket(s), 2000.00 in all
```

(Each line also carries the logger's time, thread and class; the thread name tells the two
withdrawals of step 4 apart.)

A session that waits for a lock gives up after one second, so a blocked statement shows up as a
line saying so, not as a test that hangs. Step 4 runs the second withdrawal on a real thread,
because both withdrawals are the code under test.

Each test starts with one draw holding one winning ticket, a player with 100.00 in their wallet, and
a player with nothing.

## Steps

Each step asks one more thing of what a transaction sees:

1. **Dirty reads:** see only committed work.
2. **Non-repeatable reads:** see one consistent moment across all the transaction's reads, and the
   right moment.
3. **Phantom reads:** keep the reads and the writes of one transaction on the same set of rows.
4. **Check, then act:** keep a check on one row true until the write that depends on it.

### 1. Dirty reads

*Lesson:* `READ UNCOMMITTED` lets a transaction see another's changes before they commit. If that
other transaction rolls back, what was read never existed. Every level above it sees only committed
data, and in InnoDB that costs a plain read no waiting.

*Look at:* `SafeguardingReportService.run` and its isolation level, and the time the report took in the
test's output.

### 2. Non-repeatable reads

*Lesson:* at `READ COMMITTED`, every statement gets a fresh snapshot, so two reads in one
transaction can see different data. At `REPEATABLE READ`, the transaction keeps one snapshot for all
its plain reads, taken at its first read of a table, not when the transaction starts. The rows the
others changed hold the new values; the old ones are rebuilt from the undo log for transactions whose
snapshot is older.

*Look at:* `SafeguardingReportService.run` again. The first test commits a payout between the
report's two reads of the wallets, the second just before its first read of the wallets, and
checks that the figures match the time stamp: the payout shows if it committed before the stamp,
and doesn't if it committed after. There's more than one way to make the stamp and the snapshot
the same moment; the Javadoc links the manual's page on how a transaction can be started.

### 3. Phantom reads

*Lesson:* a phantom is a row that appears in a range a transaction has already read. InnoDB's plain
reads at `REPEATABLE READ` never show one, because they read the snapshot; but an `UPDATE` in the same
transaction is a current read, and works on the rows there are now, phantoms included. A locking read
at `REPEATABLE READ` also locks the gaps between the index entries it read, so no new row can be
inserted into the range until it commits; at `READ COMMITTED` it locks only the rows it found.

*Look at:* `TicketRepository.countWinning`, and the output line of the late sale: whether it got in or waited.
`performance_schema.data_locks` shows which locks a transaction holds, gaps included.

### 4. Check, then act

*Lesson:* code that checks a value with a plain read and then writes a result computed from it can
act on a value that has already changed: two withdrawals both see 100.00, both go through, and the
second write overwrites the first, a **lost update**. The check and the write have to agree on what
they see.

*Look at:* `PayoutService.withdraw` and `WalletRepository`. The test runs a second withdrawal right after the first
one's first statement on the wallet, whatever that statement is, and its failure message says what
happened. There's more than one correct fix; one of the plausible-looking ones ends in a deadlock,
and the test's message explains that too.

## Investigation path

Money or counts that disagree with themselves, or with each other, after busy periods:

- **What ran together:** the anomaly only appears when transactions overlap. Logs with timestamps
  per transaction, or the general log in a test environment, show the interleaving.
- **The isolation level in use:** `SELECT @@transaction_isolation`, and what the application sets
  (`Connection.setTransactionIsolation`, `@Transactional(isolation = ...)`, the connection pool's
  setting, the JDBC URL).
- **Reads and writes that should agree:** a decision made from a plain `SELECT` and acted on by an
  `UPDATE`, whether on one row (a balance) or a range (the tickets of a draw). Look for
  `UPDATE ... SET x = ?` where `?` came from a read, and for counts that drive later writes.
- **Locks while it happens:** `performance_schema.data_locks` and `data_lock_waits`, or
  `sys.innodb_lock_waits`, show who holds and who waits for which lock.
- **Deadlocks:** `SHOW ENGINE INNODB STATUS` shows the latest one, with both transactions'
  statements and locks.

Related scenarios: gap-locks-and-deadlocks (next-key locks under load, and reading a deadlock
report), long-transactions-and-undo (the cost of snapshots kept open), locks-on-scanned-rows (what a
locking read locks when it has no good index), commits-and-batch-inserts (the redo and undo logs
behind snapshots and rollbacks).

## Findings

`./mvnw test -pl 03-isolation-levels -am` logs every session's statements and what the code under
test saw.

### What surprised me

<!-- Fill in. -->

### Takeaway

<!-- Fill in: what you'd tell a teammate who's about to write a read-then-write payout. -->
