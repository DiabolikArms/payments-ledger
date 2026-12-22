package io.github.diabolikarms.ledger.db;

import java.sql.SQLException;

/** Unchecked wrapper for SQL errors, keeping the SQLSTATE so callers can react to specific ones. */
public class DataAccessException extends RuntimeException {

    private static final String UNIQUE_VIOLATION = "23505";

    private final String sqlState;

    public DataAccessException(SQLException cause) {
        super(cause.getMessage(), cause);
        this.sqlState = cause.getSQLState();
    }

    public boolean isUniqueViolation() {
        return UNIQUE_VIOLATION.equals(sqlState);
    }
}
