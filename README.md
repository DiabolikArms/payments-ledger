# payments-ledger

[![CI](https://github.com/DiabolikArms/payments-ledger/actions/workflows/ci.yml/badge.svg)](https://github.com/DiabolikArms/payments-ledger/actions/workflows/ci.yml)

**Live demo: [payments-ledger-m05n.onrender.com](https://payments-ledger-m05n.onrender.com)**. Open two accounts, retry a transfer with the same key, and fire 20 transfers at once. It runs on a free server that sleeps when idle, so the first load can take up to a minute.

A small double-entry payments ledger API in **Java 21** and **PostgreSQL**. It moves money between accounts and guarantees three things, each proven by tests that fire dozens of requests at once:

| Guarantee | How |
| --- | --- |
| **No overdraft under concurrency** | Both account rows are locked with `SELECT ... FOR UPDATE` before the balance is checked |
| **No deadlocks** | Rows are always locked in ascending id order, so A-to-B and B-to-A transfers queue instead of blocking each other |
| **A retry never charges twice** | Every transfer carries an `Idempotency-Key`; a repeat returns the original transfer, backed by a unique index |

Every movement of money is an append-only ledger entry, so an account's balance always equals the sum of its entries.

## Stack

Java 21 · Javalin (lightweight HTTP) · plain JDBC · PostgreSQL · Flyway migrations · HikariCP · JUnit 5 + AssertJ · embedded PostgreSQL for tests · GitHub Actions · Docker

No heavy framework: the code is small enough to read end to end.

## API

| Method | Path | What it does |
| --- | --- | --- |
| `POST` | `/accounts` | Open an account `{ "ownerName", "currency" }` |
| `GET` | `/accounts/{id}` | Account and current balance |
| `POST` | `/accounts/{id}/deposits` | Add money from outside `{ "amountMinor" }` |
| `GET` | `/accounts/{id}/entries?limit=50` | Ledger entries, newest first |
| `POST` | `/transfers` | Move money. Requires an `Idempotency-Key` header |
| `GET` | `/transfers/{id}` | A single transfer |
| `GET` | `/health` | Liveness check |

Amounts are integers in minor units (`1250` = 12.50 EUR). Floating point is never used for money.

| Status | Error code | When |
| --- | --- | --- |
| 201 | | Transfer created |
| 200 | | Retry of an earlier request; response carries `Idempotent-Replayed: true` |
| 400 | `MISSING_IDEMPOTENCY_KEY`, `SAME_ACCOUNT`, `INVALID_AMOUNT`, `CURRENCY_MISMATCH`, ... | Bad input |
| 404 | `NOT_FOUND` | Unknown account or transfer |
| 409 | `IDEMPOTENCY_KEY_REUSED` | Same key sent with a different transfer |
| 422 | `INSUFFICIENT_FUNDS` | Not enough balance |

### Try it

```bash
docker compose up --build

# open two accounts
ALICE=$(curl -s localhost:8080/accounts -d '{"ownerName":"Alice","currency":"EUR"}' | jq -r .id)
BOB=$(curl -s localhost:8080/accounts -d '{"ownerName":"Bob","currency":"EUR"}' | jq -r .id)

# fund Alice with 100.00 EUR
curl -s localhost:8080/accounts/$ALICE/deposits -d '{"amountMinor":10000}'

# send 25.00 EUR, then send the exact same request again: the second call is a replay, not a second payment
curl -i localhost:8080/transfers -H 'Idempotency-Key: order-42' \
  -d "{\"fromAccountId\":\"$ALICE\",\"toAccountId\":\"$BOB\",\"amountMinor\":2500,\"currency\":\"EUR\"}"
curl -i localhost:8080/transfers -H 'Idempotency-Key: order-42' \
  -d "{\"fromAccountId\":\"$ALICE\",\"toAccountId\":\"$BOB\",\"amountMinor\":2500,\"currency\":\"EUR\"}"
```

## Run the tests

```bash
mvn verify
```

Tests start a real PostgreSQL in-process, so Docker is not needed. The concurrency suite covers:

- 50 parallel transfers against an account that can afford only 20: exactly 20 succeed and the balance ends at 0, never below
- 100 opposing transfers (A to B and B to A at once) finish without deadlock
- 20 racing retries with the same idempotency key move money exactly once

## Project layout

```
src/main/java/io/github/diabolikarms/ledger
├── api/       HTTP routes and error mapping (Javalin)
├── service/   Transfer and account rules: locking, idempotency, validation
├── repo/      Plain JDBC, one class per table
├── db/        Connection pool, transactions, Flyway
└── domain/    Records and error types
src/main/resources/db/migration   SQL schema
```

## Design notes

Why each decision was made, and what I would build next: [docs/DESIGN.md](docs/DESIGN.md).

---

Built by [Abhishek Kumar](https://www.linkedin.com/in/abhishek-kumar-5b3513249/).
