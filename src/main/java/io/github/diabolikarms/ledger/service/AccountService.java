package io.github.diabolikarms.ledger.service;

import io.github.diabolikarms.ledger.db.Database;
import io.github.diabolikarms.ledger.domain.ApiException;
import io.github.diabolikarms.ledger.domain.Models.Account;
import io.github.diabolikarms.ledger.domain.Models.LedgerEntry;
import io.github.diabolikarms.ledger.repo.AccountRepository;
import io.github.diabolikarms.ledger.repo.LedgerRepository;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

public final class AccountService {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final int MAX_PAGE = 200;

    private final Database db;
    private final AccountRepository accounts = new AccountRepository();
    private final LedgerRepository ledger = new LedgerRepository();

    public AccountService(Database db) {
        this.db = db;
    }

    public Account create(String ownerName, String currency) {
        if (ownerName == null || ownerName.isBlank()) {
            throw ApiException.badRequest("INVALID_OWNER", "ownerName is required");
        }
        requireCurrency(currency);
        Account account = new Account(UUID.randomUUID(), ownerName.trim(), currency, 0, now());
        return db.inTransaction(conn -> {
            accounts.insert(conn, account);
            return account;
        });
    }

    public Account get(UUID id) {
        return db.inTransaction(conn -> accounts.find(conn, id)
                .orElseThrow(() -> ApiException.notFound("Account " + id + " not found")));
    }

    /** Adds money from outside the system. Recorded as a DEPOSIT entry so the ledger stays complete. */
    public Account deposit(UUID id, long amountMinor) {
        if (amountMinor <= 0) {
            throw ApiException.badRequest("INVALID_AMOUNT", "amountMinor must be positive");
        }
        return db.inTransaction(conn -> {
            Account account = accounts.findForUpdate(conn, id)
                    .orElseThrow(() -> ApiException.notFound("Account " + id + " not found"));
            long newBalance = Math.addExact(account.balanceMinor(), amountMinor);
            accounts.updateBalance(conn, id, newBalance);
            ledger.insert(conn, id, null, amountMinor, "DEPOSIT", now());
            return new Account(id, account.ownerName(), account.currency(), newBalance, account.createdAt());
        });
    }

    public List<LedgerEntry> entries(UUID id, int limit) {
        int pageSize = Math.max(1, Math.min(limit, MAX_PAGE));
        return db.inTransaction(conn -> {
            if (accounts.find(conn, id).isEmpty()) {
                throw ApiException.notFound("Account " + id + " not found");
            }
            return ledger.listForAccount(conn, id, pageSize);
        });
    }

    /** True when the stored balance equals the sum of the account's ledger entries. */
    public boolean isBalanced(UUID id) {
        return db.inTransaction(conn -> {
            Account account = accounts.find(conn, id)
                    .orElseThrow(() -> ApiException.notFound("Account " + id + " not found"));
            return account.balanceMinor() == ledger.sumForAccount(conn, id);
        });
    }

    static void requireCurrency(String currency) {
        if (currency == null || !CURRENCY.matcher(currency).matches()) {
            throw ApiException.badRequest("INVALID_CURRENCY", "currency must be a 3-letter ISO code such as EUR");
        }
    }

    static Instant now() {
        // Postgres stores microseconds, so truncate to keep in-memory and stored values identical.
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
