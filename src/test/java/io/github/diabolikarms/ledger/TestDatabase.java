package io.github.diabolikarms.ledger;

import io.github.diabolikarms.ledger.db.Database;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Statement;

/** Starts one real PostgreSQL for the whole test run and wipes the tables between tests. */
final class TestDatabase {

    private static Database database;

    private TestDatabase() {
    }

    static synchronized Database get() {
        if (database == null) {
            try {
                EmbeddedPostgres postgres = EmbeddedPostgres.start();
                database = new Database(postgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres");
                database.migrate();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    database.close();
                    try {
                        postgres.close();
                    } catch (IOException ignored) {
                        // shutting down anyway
                    }
                }));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return database;
    }

    static void reset() {
        get().inTransaction(conn -> {
            try (Statement st = conn.createStatement()) {
                st.execute("TRUNCATE ledger_entries, transfers, accounts");
            }
            return null;
        });
    }
}
