# What a transaction sees

Background for the isolation levels: why databases offer a choice, what the standard promises, how
engines actually keep those promises, and what happened to systems that read-then-wrote money.

## Why there is a choice

The simplest correct database runs one transaction at a time. Nobody builds one, because it can't
use more than one CPU, and every transaction waits for the slowest. Running transactions at the
same time is the point; the question is how much each one may see of the others while they run.

Seeing less costs more: more locks, more waiting, more transactions refused and retried. So the SQL
standard (SQL-92) defines four **isolation levels**, each named after what it rules out, and leaves
the choice to the application:

| Level | Dirty read | Non-repeatable read | Phantom read |
|---|---|---|---|
| `READ UNCOMMITTED` | possible | possible | possible |
| `READ COMMITTED` | prevented | possible | possible |
| `REPEATABLE READ` | prevented | prevented | possible |
| `SERIALIZABLE` | prevented | prevented | prevented |

`SERIALIZABLE` means the result is the same as some order of running the transactions one after
another. Everything below it allows some interleavings that no serial order could produce.

## What the standard leaves out

In 1995, Berenson, Bernstein, Gray, Melton and the O'Neils published "A Critique of ANSI SQL
Isolation Levels". They showed the standard's three phenomena don't describe real engines well,
and named the anomalies the table misses:

- **Lost update:** two transactions read the same value, both compute a new one from it, both write;
  the second write erases the first. That's step 4.
- **Write skew:** two transactions read the same rows, each checks a rule across them, each writes a
  *different* row; both pass the check, and together they break the rule. For example, two
  withdrawals from two accounts that must jointly stay above zero.
- **Snapshot isolation:** the paper also defined the multiversion level most engines actually
  implement: every transaction reads from one snapshot, and a commit is refused if it wrote a row
  that someone else wrote and committed since the snapshot. It prevents lost updates, but not write
  skew.

The standard's levels describe what's *prevented*; real engines are defined by *how* they prevent
it, and the how decides what slips through.

## How the engines keep their promises

| | MySQL (InnoDB) | PostgreSQL | Oracle | SQL Server |
|---|---|---|---|---|
| Default level | `REPEATABLE READ` | `READ COMMITTED` | `READ COMMITTED` | `READ COMMITTED` |
| Plain reads | from a snapshot (MVCC), never block | from a snapshot, never block | from a snapshot, never block | take shared locks and wait, unless read committed snapshot isolation is on |
| `REPEATABLE READ` | one snapshot per transaction; locking reads take next-key locks | snapshot isolation: a concurrent update to the same row fails the transaction with a serialization error | not offered | keeps shared locks on rows read until commit |
| `SERIALIZABLE` | plain reads become locking reads (`FOR SHARE`) when autocommit is off | serializable snapshot isolation: detects dangerous patterns and aborts one transaction | snapshot isolation (the error is ORA-08177) | range locks |
| Lost update at its default | possible, as in step 4 | possible | possible | possible |

Two differences matter most for code that moves between engines:

- **MySQL's `REPEATABLE READ` is not snapshot isolation.** PostgreSQL's `REPEATABLE READ` would have
  refused step 4's second write with a serialization error, so the application retries. InnoDB
  doesn't check: the `UPDATE` simply changes the current row. A payout that's safe on PostgreSQL's
  `REPEATABLE READ` loses money on MySQL's.
- **Defaults differ.** The same Spring code with `@Transactional` and no isolation set runs at
  `REPEATABLE READ` on MySQL and at `READ COMMITTED` on PostgreSQL, Oracle and SQL Server. Code
  tested on one and deployed on another sees different things.

In Spring, `@Transactional(isolation = Isolation.READ_COMMITTED)` sets the level for one
transaction; without it, the database's default applies. Many teams running MySQL switch the whole
application to `READ COMMITTED`, which has fewer gap locks and so fewer deadlocks, and handle the
cases that need more with locking reads.

## Two ways to make check and write agree

- **Pessimistic: lock it as you read it.** `SELECT ... FOR UPDATE` reads the current row and holds
  an exclusive lock until commit, so the check stays true until the write. Others wait. Simple and
  correct; under contention it serialises access to that row.
- **Let the write check.** `UPDATE wallet SET balance_cents = balance_cents - ? WHERE player_id = ?
  AND balance_cents >= ?`, then look at how many rows changed. One statement, nothing read in
  between. Works when the rule fits in a `WHERE` clause.
- **Optimistic: detect, then retry.** A version column checked in the `UPDATE`'s `WHERE`
  (JPA's `@Version`): if someone else changed the row since you read it, nothing is updated, and the
  application retries or reports a conflict. No locks held while the user thinks, at the price of
  retries under contention.

`FOR SHARE` looks like a lighter version of `FOR UPDATE` and isn't: two transactions can both hold a
shared lock on the row, and then neither can get the exclusive lock its write needs. InnoDB detects
the deadlock and rolls one of them back.

## Real cases

**Flexcoin, 2014.** A Canadian bitcoin bank lost the 896 BTC in its hot wallet to an attacker who
exploited, in the company's words, a flaw in the code for transfers between users, and shut down
days later. The ACIDRain paper (below) names it as a system bankrupted by a concurrency attack:
requests running at the same time that each passed a balance check the others were invalidating.

**Starbucks gift cards, 2015.** A security researcher found that two balance transfers between his
own gift cards, sent at almost the same moment, were both applied: two transfers of 5 dollars left
15 on the receiving card. A race between the balance check and the update, reported and fixed.

**ACIDRain, 2017.** Warszawski and Bailis analysed 12 open-source e-commerce applications, found 22
attacks of this kind (overspending gift cards, corrupting inventory, stealing stock), and showed
they come from applications running at their database's default isolation level and assuming more
than it promises.

**Jepsen on MySQL 8.0.34, 2023.** Jepsen's analysis confirmed that MySQL's `REPEATABLE READ` allows
lost updates and other anomalies, and satisfies neither the formal definition of repeatable read
nor the standard's: stronger than `READ COMMITTED`, weaker than its name. MariaDB later added an
option that makes InnoDB refuse such writes at `REPEATABLE READ`.

## Key points

- An isolation level is a promise about what a transaction sees of others; the engine decides how
  it keeps it, and the how decides what slips through.
- InnoDB's plain reads come from a snapshot; locking reads and writes work on the current rows. Mixing
  the two in one decision is the classic bug.
- Read-then-write on money needs a locking read, a write that checks its own condition, or a version
  check. The isolation level alone won't do it on MySQL.
- Defaults differ between engines: know which level your code actually runs at.

## Sources

- [Berenson et al., A Critique of ANSI SQL Isolation Levels (1995)](https://arxiv.org/abs/cs/0701157)
- [Warszawski and Bailis, ACIDRain (SIGMOD 2017), summary](https://blog.acolyer.org/2017/08/07/acidrain-concurrency-related-attacks-on-database-backed-web-applications/)
- [Jepsen: MySQL 8.0.34 (2023)](https://jepsen.io/analyses/mysql-8.0.34)
- [Flexcoin shuts down after theft (The Register, 2014)](https://www.theregister.com/2014/03/04/bitcoin_bank_flexcoin_shuts_down_after_hackers_strike/)
- [Race condition exploit in Starbucks gift cards (Schneier, 2015)](https://www.schneier.com/blog/archives/2015/05/race_condition_.html)
- [MySQL manual: transaction isolation levels](https://dev.mysql.com/doc/refman/8.4/en/innodb-transaction-isolation-levels.html)
- [MySQL manual: locking reads](https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html)
