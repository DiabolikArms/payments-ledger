package io.github.diabolikarms.ledger.repo;

import io.github.diabolikarms.ledger.domain.Models.LedgerEntry;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Append-only ledger entries. Rows are only ever inserted, never updated or deleted. */
public final class LedgerRepository {

    public void insert(Connection conn, UUID accountId, UUID transferId, long amountMinor,
                       String entryType, Instant createdAt) throws SQLException {
        String sql = "INSERT INTO ledger_entries (account_id, transfer_id, amount_minor, entry_type, created_at) "
                + "VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, accountId);
            if (transferId == null) {
                ps.setNull(2, Types.OTHER); // deposits are not part of a transfer
            } else {
                ps.setObject(2, transferId);
            }
            ps.setLong(3, amountMinor);
            ps.setString(4, entryType);
            ps.setTimestamp(5, Timestamp.from(createdAt));
            ps.executeUpdate();
        }
    }

    /** Newest first. */
    public List<LedgerEntry> listForAccount(Connection conn, UUID accountId, int limit) throws SQLException {
        String sql = "SELECT id, account_id, transfer_id, amount_minor, entry_type, created_at "
                + "FROM ledger_entries WHERE account_id = ? ORDER BY id DESC LIMIT ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, accountId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                List<LedgerEntry> entries = new ArrayList<>();
                while (rs.next()) {
                    entries.add(new LedgerEntry(
                            rs.getLong("id"),
                            rs.getObject("account_id", UUID.class),
                            rs.getObject("transfer_id", UUID.class),
                            rs.getLong("amount_minor"),
                            rs.getString("entry_type"),
                            rs.getTimestamp("created_at").toInstant()));
                }
                return entries;
            }
        }
    }

    /** Used to check the core invariant: balance == sum of entries. */
    public long sumForAccount(Connection conn, UUID accountId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COALESCE(SUM(amount_minor), 0) FROM ledger_entries WHERE account_id = ?")) {
            ps.setObject(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}
