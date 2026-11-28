# Ticket Day

**What breaks in MySQL when a lottery platform grows, and how do you find it and fix it?**

A lottery broker's backend under draw-day load: users, wallets, draws, tickets, payments. Each
scenario starts from a symptom such a platform would see (an import that misses its deadline, a
page that times out, payouts sent twice), isolates the mechanism behind it, and works through it in
steps with given tests.

## Scope

- **Topics:** InnoDB internals, indexes and the optimizer, locking, transactions, MVCC,
  connection pooling, dual writes, online schema changes, replication
- **Tools:** MySQL (started by Testcontainers, so Docker must be running), Spring Boot, Flyway,
  JUnit 5, `performance_schema`; for data access, whichever tool fits each scenario: plain JDBC,
  `JdbcTemplate` and `JdbcClient`, JPA with Hibernate, and others
- **Not covered:** other databases, cloud-managed MySQL specifics

## Layout

- `database`: the shared MySQL container, the schema migrations, and helpers to read server
  counters
- `NN-name`: one module per scenario, with its own README

## Scenarios

1. [Commits and batch inserts](01-commits-and-batch-inserts/README.md): a partner's nightly
   ticket file takes an hour to import.
2. [Composite and covering indexes](02-composite-and-covering-indexes/README.md): "My tickets"
   takes seconds to open for the players who play the most.
3. [Isolation levels](03-isolation-levels/README.md): after draw day, a safeguarding report that
   counted money nobody held, a prize pool paid out twice, and a withdrawal paid out twice.

Planned scenarios, in build order: [ROADMAP.md](ROADMAP.md).

## Background

- [MySQL stories](docs/mysql-stories.md): companies, incidents and controversies, with sources
- [Scaling past one primary](docs/scaling-ladder.md): the steps from one database to many, their
  costs, and how teams work around them

## Running

```
./mvnw test
```

One scenario: `./mvnw test -pl 01-commits-and-batch-inserts -am`.
