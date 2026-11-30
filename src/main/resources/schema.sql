-- ApexCore Ledger Schema (Neon PostgreSQL)
-- This schema is append-only: no UPDATE or DELETE operations are permitted.

CREATE TABLE IF NOT EXISTS ledger_entries (
    id                BIGSERIAL PRIMARY KEY,
    trade_id          VARCHAR(36)     NOT NULL,
    order_id          VARCHAR(36)     NOT NULL,
    symbol            VARCHAR(20)     NOT NULL,
    entry_type        VARCHAR(6)      NOT NULL CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    asset_class       VARCHAR(5)      NOT NULL CHECK (asset_class IN ('STOCK', 'CASH')),
    amount            NUMERIC(19, 8)  NOT NULL,
    price             NUMERIC(19, 8)  NOT NULL,
    wal_sequence_id   BIGINT          NOT NULL,
    timestamp         TIMESTAMPTZ     NOT NULL DEFAULT NOW()
);

-- Performance indexes
CREATE INDEX IF NOT EXISTS idx_ledger_trade_id
    ON ledger_entries (trade_id);

CREATE INDEX IF NOT EXISTS idx_ledger_order_id
    ON ledger_entries (order_id);

CREATE INDEX IF NOT EXISTS idx_ledger_symbol_ts
    ON ledger_entries (symbol, timestamp DESC);

CREATE INDEX IF NOT EXISTS idx_ledger_wal_seq
    ON ledger_entries (wal_sequence_id DESC);

-- Audit view: verify ΣDebits = ΣCredits per trade
CREATE OR REPLACE VIEW ledger_balance_check AS
SELECT
    trade_id,
    SUM(CASE WHEN entry_type = 'DEBIT'  THEN amount ELSE 0 END) AS total_debits,
    SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE 0 END) AS total_credits,
    SUM(CASE WHEN entry_type = 'DEBIT'  THEN amount ELSE 0 END) -
    SUM(CASE WHEN entry_type = 'CREDIT' THEN amount ELSE 0 END) AS imbalance
FROM ledger_entries
GROUP BY trade_id;

COMMENT ON TABLE ledger_entries IS 'Append-only double-entry financial ledger. No UPDATE or DELETE permitted.';

-- ── ApexCore Institutional Users Table ─────────────────────────────
CREATE TABLE IF NOT EXISTS users (
    id                BIGSERIAL PRIMARY KEY,
    username          VARCHAR(50)     NOT NULL UNIQUE,
    email             VARCHAR(100)    NOT NULL UNIQUE,
    password_hash     VARCHAR(255)    NOT NULL,
    full_name         VARCHAR(100)    NOT NULL,
    role              VARCHAR(20)     NOT NULL DEFAULT 'TRADER',
    buying_power      NUMERIC(19, 4)  NOT NULL DEFAULT 10000000.0000,
    desk              VARCHAR(50)     DEFAULT 'EQUITIES_QUANT',
    created_at        TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    last_login_at     TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_users_username ON users (username);
CREATE INDEX IF NOT EXISTS idx_users_email ON users (email);

