package io.github.diabolikarms.ledger.service;

import io.github.diabolikarms.ledger.db.DataAccessException;
import io.github.diabolikarms.ledger.db.Database;
import io.github.diabolikarms.ledger.domain.ApiException;
import io.github.diabolikarms.ledger.domain.Models.Account;
import io.github.diabolikarms.ledger.domain.Models.Transfer;
import io.github.diabolikarms.ledger.domain.Models.TransferRequest;
import io.github.diabolikarms.ledger.domain.Models.TransferResult;
import io.github.diabolikarms.ledger.repo.AccountRepository;
import io.github.diabolikarms.ledger.repo.LedgerRepository;
import io.github.diabolikarms.ledger.repo.TransferRepository;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Moves money between two accounts.
 *
 * <p>Three guarantees, each covered by tests:
 * <ol>
 *   <li><b>No overdraft under concurrency.</b> Both account rows are locked (SELECT ... FOR UPDATE)
 *       before the balance is checked, so two transfers can never both spend the same money.</li>
 *   <li><b>No deadlocks.</b> Rows are always locked in ascending id order, so A-to-B and B-to-A
 *       transfers running at the same time queue up instead of waiting on each other forever.</li>
 *   <li><b>Exactly-once effect.</b> Each request carries an idempotency key. A retry with the same key
 *       returns the original transfer instead of moving money again.</li>
 * </ol>
 */
public final class TransferService {

    private static final int MAX_KEY_LENGTH = 255;

    private final Database db;
    private final AccountRepository accounts = new AccountRepository();
    private final TransferRepository transfers = new TransferRepository();
    private final LedgerRepository ledger = new LedgerRepository();

    public TransferService(Database db) {
        this.db = db;
    }

    public TransferResult transfer(String idempotencyKey, TransferRequest request) {
        validate(idempotencyKey, request);
        try {
            return db.inTransaction(conn -> execute(conn, idempotencyKey, request));
        } catch (DataAccessException e) {
            // Safety net: a request with the same key committed between our check and our insert.
            // The unique index on idempotency_key rejected ours, so return the one that won.
            if (e.isUniqueViolation()) {
                return db.inTransaction(conn -> findReplay(conn, idempotencyKey, request))
                        .orElseThrow(() -> e);
            }
            throw e;
        }
    }

    public Transfer get(UUID id) {
        return db.inTransaction(conn -> transfers.findById(conn, id)
                .orElseThrow(() -> ApiException.notFound("Transfer " + id + " not found")));
    }

    private TransferResult execute(Connection conn, String key, TransferRequest request) throws SQLException {
        Map<UUID, Account> locked = lockInIdOrder(conn, request.fromAccountId(), request.toAccountId());

        // Checked after locking: a concurrent request with the same key has now either committed or rolled back.
        Optional<TransferResult> replay = findReplay(conn, key, request);
        if (replay.isPresent()) {
            return replay.get();
        }

        Account from = locked.get(request.fromAccountId());
        Account to = locked.get(request.toAccountId());
        if (!from.currency().equals(request.currency()) || !to.currency().equals(request.currency())) {
            throw ApiException.badRequest("CURRENCY_MISMATCH",
                    "Both accounts must hold " + request.currency());
        }
        if (from.balanceMinor() < request.amountMinor()) {
            throw ApiException.insufficientFunds("Account " + from.id() + " has insufficient funds");
        }

        Transfer transfer = new Transfer(UUID.randomUUID(), key, from.id(), to.id(),
                request.amountMinor(), request.currency(), AccountService.now());
        transfers.insert(conn, transfer);
        accounts.updateBalance(conn, from.id(), from.balanceMinor() - request.amountMinor());
        accounts.updateBalance(conn, to.id(), Math.addExact(to.balanceMinor(), request.amountMinor()));
        ledger.insert(conn, from.id(), transfer.id(), -request.amountMinor(), "DEBIT", transfer.createdAt());
        ledger.insert(conn, to.id(), transfer.id(), request.amountMinor(), "CREDIT", transfer.createdAt());
        return new TransferResult(transfer, false);
    }

    private Map<UUID, Account> lockInIdOrder(Connection conn, UUID a, UUID b) throws SQLException {
        Map<UUID, Account> locked = new HashMap<>();
        for (UUID id : Stream.of(a, b).sorted().toList()) {
            Account account = accounts.findForUpdate(conn, id)
                    .orElseThrow(() -> ApiException.notFound("Account " + id + " not found"));
            locked.put(id, account);
        }
        return locked;
    }

    private Optional<TransferResult> findReplay(Connection conn, String key, TransferRequest request)
            throws SQLException {
        Optional<Transfer> existing = transfers.findByIdempotencyKey(conn, key);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        if (!existing.get().matches(request)) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used for a different transfer");
        }
        return Optional.of(new TransferResult(existing.get(), true));
    }

    private static void validate(String key, TransferRequest request) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("MISSING_IDEMPOTENCY_KEY", "Idempotency-Key header is required");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key is too long");
        }
        if (request == null || request.fromAccountId() == null || request.toAccountId() == null) {
            throw ApiException.badRequest("INVALID_ACCOUNT", "fromAccountId and toAccountId are required");
        }
        if (request.fromAccountId().equals(request.toAccountId())) {
            throw ApiException.badRequest("SAME_ACCOUNT", "Cannot transfer to the same account");
        }
        if (request.amountMinor() <= 0) {
            throw ApiException.badRequest("INVALID_AMOUNT", "amountMinor must be positive");
        }
        AccountService.requireCurrency(request.currency());
    }
}
