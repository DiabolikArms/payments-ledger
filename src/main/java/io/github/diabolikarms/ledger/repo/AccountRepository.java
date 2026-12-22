package io.github.diabolikarms.ledger.repo;

import io.github.diabolikarms.ledger.domain.Models.Account;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

/** Plain JDBC access to the accounts table. Every method runs on the caller's transaction. */
public final class AccountRepository {

    private static final String COLUMNS = "id, owner_name, currency, balance_minor, created_at";

    public void insert(Connection conn, Account account) throws SQLException {
        String sql = "INSERT INTO accounts (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, account.id());
            ps.setString(2, account.ownerName());
            ps.setString(3, account.currency());
            ps.setLong(4, account.balanceMinor());
            ps.setTimestamp(5, Timestamp.from(account.createdAt()));
            ps.executeUpdate();
        }
    }

    public Optional<Account> find(Connection conn, UUID id) throws SQLException {
        return select(conn, "SELECT " + COLUMNS + " FROM accounts WHERE id = ?", id);
    }

    /**
     * Reads the account and holds a row lock on it until the transaction ends.
     * Any other transaction that wants to change this balance waits here.
     */
    public Optional<Account> findForUpdate(Connection conn, UUID id) throws SQLException {
        return select(conn, "SELECT " + COLUMNS + " FROM accounts WHERE id = ? FOR UPDATE", id);
    }

    public void updateBalance(Connection conn, UUID id, long newBalanceMinor) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE accounts SET balance_minor = ? WHERE id = ?")) {
            ps.setLong(1, newBalanceMinor);
            ps.setObject(2, id);
            ps.executeUpdate();
        }
    }

    private Optional<Account> select(Connection conn, String sql, UUID id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    private static Account map(ResultSet rs) throws SQLException {
        return new Account(
                rs.getObject("id", UUID.class),
                rs.getString("owner_name"),
                rs.getString("currency"),
                rs.getLong("balance_minor"),
                rs.getTimestamp("created_at").toInstant());
    }
}
