-- Money is stored as BIGINT minor units (paise, cents), never as floating point.

CREATE TABLE accounts (
    id            UUID        PRIMARY KEY,
    owner_name    TEXT        NOT NULL,
    currency      CHAR(3)     NOT NULL,
    balance_minor BIGINT      NOT NULL CHECK (balance_minor >= 0),
    created_at    TIMESTAMPTZ NOT NULL
);

CREATE TABLE transfers (
    id              UUID        PRIMARY KEY,
    idempotency_key TEXT        NOT NULL UNIQUE,
    from_account_id UUID        NOT NULL REFERENCES accounts (id),
    to_account_id   UUID        NOT NULL REFERENCES accounts (id),
    amount_minor    BIGINT      NOT NULL CHECK (amount_minor > 0),
    currency        CHAR(3)     NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    CHECK (from_account_id <> to_account_id)
);

-- Double-entry ledger: every movement of money is an append-only row.
-- An account's balance must always equal the sum of its entries.
CREATE TABLE ledger_entries (
    id           BIGSERIAL   PRIMARY KEY,
    account_id   UUID        NOT NULL REFERENCES accounts (id),
    transfer_id  UUID        REFERENCES transfers (id),
    amount_minor BIGINT      NOT NULL CHECK (amount_minor <> 0),
    entry_type   TEXT        NOT NULL CHECK (entry_type IN ('DEPOSIT', 'DEBIT', 'CREDIT')),
    created_at   TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_ledger_entries_account ON ledger_entries (account_id, id DESC);
