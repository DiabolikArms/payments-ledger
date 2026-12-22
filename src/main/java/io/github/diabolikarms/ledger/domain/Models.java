package io.github.diabolikarms.ledger.domain;

import java.time.Instant;
import java.util.UUID;

/** Domain records. Amounts are always minor units (for example paise or cents) held in a long. */
public final class Models {

    private Models() {
    }

    public record Account(UUID id, String ownerName, String currency, long balanceMinor, Instant createdAt) {
    }

    public record Transfer(UUID id, String idempotencyKey, UUID fromAccountId, UUID toAccountId,
                           long amountMinor, String currency, Instant createdAt) {

        /** True when a retried request carries exactly the same instruction as this transfer. */
        public boolean matches(TransferRequest request) {
            return fromAccountId.equals(request.fromAccountId())
                    && toAccountId.equals(request.toAccountId())
                    && amountMinor == request.amountMinor()
                    && currency.equals(request.currency());
        }
    }

    public record LedgerEntry(long id, UUID accountId, UUID transferId, long amountMinor,
                              String entryType, Instant createdAt) {
    }

    public record TransferRequest(UUID fromAccountId, UUID toAccountId, long amountMinor, String currency) {
    }

    public record TransferResult(Transfer transfer, boolean replayed) {
    }

    public record CreateAccountRequest(String ownerName, String currency) {
    }

    public record DepositRequest(long amountMinor) {
    }
}
