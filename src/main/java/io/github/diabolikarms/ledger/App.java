package io.github.diabolikarms.ledger;

import io.github.diabolikarms.ledger.api.ApiServer;
import io.github.diabolikarms.ledger.db.Database;
import io.github.diabolikarms.ledger.service.AccountService;
import io.github.diabolikarms.ledger.service.TransferService;

/** Entry point. Configuration comes from environment variables so the same jar runs locally and in a container. */
public final class App {

    private App() {
    }

    public static void main(String[] args) {
        Database db = new Database(
                env("DB_URL", "jdbc:postgresql://localhost:5432/ledger"),
                env("DB_USER", "ledger"),
                env("DB_PASSWORD", "ledger"),
                Integer.parseInt(env("DB_POOL_SIZE", "10")));
        db.migrate();

        ApiServer.create(new AccountService(db), new TransferService(db))
                .start(Integer.parseInt(env("PORT", "8080")));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
