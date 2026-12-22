package io.github.diabolikarms.ledger.repo;

import io.github.diabolikarms.ledger.domain.Models.Transfer;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

/** Plain JDBC access to the transfers table. */
public final class TransferRepository {

    private static final String COLUMNS =
            "id, idempotency_key, from_account_id, to_account_id, amount_minor, currency, created_at";

    public void insert(Connection conn, Transfer t) throws SQLException {
        String sql = "INSERT INTO transfers (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, t.id());
            ps.setString(2, t.idempotencyKey());
            ps.setObject(3, t.fromAccountId());
            ps.setObject(4, t.toAccountId());
            ps.setLong(5, t.amountMinor());
            ps.setString(6, t.currency());
            ps.setTimestamp(7, Timestamp.from(t.createdAt()));
            ps.executeUpdate();
        }
    }

    public Optional<Transfer> findById(Connection conn, UUID id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT " + COLUMNS + " FROM transfers WHERE id = ?")) {
            ps.setObject(1, id);
            return one(ps);
        }
    }

    public Optional<Transfer> findByIdempotencyKey(Connection conn, String key) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT " + COLUMNS + " FROM transfers WHERE idempotency_key = ?")) {
            ps.setString(1, key);
            return one(ps);
        }
    }

    private static Optional<Transfer> one(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(new Transfer(
                    rs.getObject("id", UUID.class),
                    rs.getString("idempotency_key"),
                    rs.getObject("from_account_id", UUID.class),
                    rs.getObject("to_account_id", UUID.class),
                    rs.getLong("amount_minor"),
                    rs.getString("currency"),
                    rs.getTimestamp("created_at").toInstant()));
        }
    }
}
