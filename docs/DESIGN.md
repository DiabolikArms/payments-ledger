# Design notes

## Money is a `long` of minor units

`0.1 + 0.2` is not `0.3` in floating point. Storing `1250` for 12.50 EUR keeps every sum exact. The database enforces it too: `balance_minor BIGINT CHECK (balance_minor >= 0)`, so even a bug in the code cannot push a balance below zero.

## Double-entry ledger

Balances are a cache. The source of truth is `ledger_entries`, an append-only table:

- a deposit writes one `DEPOSIT` entry
- a transfer writes a `DEBIT` (negative) on the sender and a `CREDIT` (positive) on the receiver, in the same transaction

So `balance == SUM(entries)` must always hold. The tests check this invariant after every concurrency scenario.

## Preventing double spending

Two transfers of 60 from an account holding 100 must not both succeed. The race is:

1. Request A reads balance 100, sees 60 is fine
2. Request B reads balance 100, sees 60 is fine
3. Both write: 40 is spent that never existed

The fix is to take a row lock **before** reading the balance:

```sql
SELECT ... FROM accounts WHERE id = ? FOR UPDATE
```

B now waits at step 2 until A commits, then reads the new balance (40) and is rejected with `INSUFFICIENT_FUNDS`. PostgreSQL's default isolation, READ COMMITTED, is enough here: after the lock is granted, the row it returns is the latest committed version.

### Alternatives considered

- **SERIALIZABLE isolation** also works, but turns contention into serialization failures that every caller must retry. Explicit locks make the waiting predictable.
- **Optimistic locking** (a `version` column, retry on conflict) suits low contention. A hot merchant account receiving many payments would retry constantly.
- **A single `UPDATE ... SET balance = balance - ? WHERE balance >= ?`** is atomic for one account, but a transfer touches two rows and must also write ledger entries, so a transaction with locks is clearer.

## Avoiding deadlocks

If A-to-B locks A then B, while B-to-A locks B then A, each can hold one lock and wait forever for the other. PostgreSQL would detect it and kill one transaction, but that is a failed payment.

Every transfer locks its two accounts in **ascending UUID order**, whatever the direction. With one global order, a cycle of waits cannot form. `ConcurrencyTest.opposingTransfersDoNotDeadlock` runs 100 opposing transfers at once to prove it.

## Idempotency

Networks fail after the server has done the work but before the client sees the response. The client retries, and without protection pays twice.

Every `POST /transfers` must send an `Idempotency-Key` (for example, the order id). The service:

1. Locks both accounts
2. Looks up the key. If found with the **same** instruction, it returns the original transfer (`200`, `Idempotent-Replayed: true`). If found with a **different** instruction, it returns `409 IDEMPOTENCY_KEY_REUSED`, because that is a client bug
3. Otherwise moves the money and stores the key

The key is checked *after* taking the locks, so a concurrent request with the same key has already committed or rolled back. As a last safety net, `transfers.idempotency_key` has a `UNIQUE` index: if two requests ever slip past the check, the database rejects the second insert and the service returns the winner.

## Layering

`api` only parses input and maps errors. `service` holds every business rule. `repo` is plain SQL with no logic. Each service method runs inside one database transaction via `Database.inTransaction`, which commits on success and rolls back on any exception, so a failed check never leaves half a transfer behind.

## What I would add next

- **Outbox table** to publish a `TransferCompleted` event in the same transaction, for notifications and analytics
- **Cursor pagination** for ledger entries instead of `LIMIT`
- **Authentication** and per-account ownership checks
- **Expiry for idempotency keys** (for example 24 hours) so the table does not grow forever
- **Multi-currency transfers** with an FX rate captured at transfer time
- **Metrics and tracing**: transfer latency, lock wait time, rejection counts
