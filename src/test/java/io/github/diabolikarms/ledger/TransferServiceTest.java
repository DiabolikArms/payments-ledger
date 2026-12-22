package io.github.diabolikarms.ledger;

import io.github.diabolikarms.ledger.domain.ApiException;
import io.github.diabolikarms.ledger.domain.Models.Account;
import io.github.diabolikarms.ledger.domain.Models.TransferRequest;
import io.github.diabolikarms.ledger.domain.Models.TransferResult;
import io.github.diabolikarms.ledger.service.AccountService;
import io.github.diabolikarms.ledger.service.TransferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransferServiceTest {

    private final AccountService accounts = new AccountService(TestDatabase.get());
    private final TransferService transfers = new TransferService(TestDatabase.get());

    private Account alice;
    private Account bob;

    @BeforeEach
    void setUp() {
        TestDatabase.reset();
        alice = accounts.deposit(accounts.create("Alice", "EUR").id(), 10_000);
        bob = accounts.create("Bob", "EUR");
    }

    @Test
    void movesMoneyAndKeepsBothLedgersBalanced() {
        TransferResult result = transfers.transfer("key-1", request(alice, bob, 2_500));

        assertThat(result.replayed()).isFalse();
        assertThat(accounts.get(alice.id()).balanceMinor()).isEqualTo(7_500);
        assertThat(accounts.get(bob.id()).balanceMinor()).isEqualTo(2_500);
        var bobEntries = accounts.entries(bob.id(), 10);
        assertThat(bobEntries).hasSize(1);
        assertThat(bobEntries.get(0).entryType()).isEqualTo("CREDIT");
        assertThat(bobEntries.get(0).amountMinor()).isEqualTo(2_500);
        assertThat(accounts.isBalanced(alice.id())).isTrue();
        assertThat(accounts.isBalanced(bob.id())).isTrue();
    }

    @Test
    void retryWithSameKeyReturnsOriginalTransferAndChargesOnce() {
        TransferResult first = transfers.transfer("key-1", request(alice, bob, 1_000));
        TransferResult retry = transfers.transfer("key-1", request(alice, bob, 1_000));

        assertThat(retry.replayed()).isTrue();
        assertThat(retry.transfer().id()).isEqualTo(first.transfer().id());
        assertThat(accounts.get(alice.id()).balanceMinor()).isEqualTo(9_000);
    }

    @Test
    void reusingKeyForDifferentTransferIsRejected() {
        transfers.transfer("key-1", request(alice, bob, 1_000));

        assertThatThrownBy(() -> transfers.transfer("key-1", request(alice, bob, 2_000)))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void insufficientFundsLeavesBalancesUntouched() {
        assertThatThrownBy(() -> transfers.transfer("key-1", request(alice, bob, 10_001)))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INSUFFICIENT_FUNDS");

        assertThat(accounts.get(alice.id()).balanceMinor()).isEqualTo(10_000);
        assertThat(accounts.get(bob.id()).balanceMinor()).isZero();
    }

    @Test
    void rejectsInvalidRequests() {
        assertCode(() -> transfers.transfer("k", request(alice, alice, 100)), "SAME_ACCOUNT");
        assertCode(() -> transfers.transfer("k", request(alice, bob, 0)), "INVALID_AMOUNT");
        assertCode(() -> transfers.transfer("k", request(alice, bob, -5)), "INVALID_AMOUNT");
        assertCode(() -> transfers.transfer(" ", request(alice, bob, 100)), "MISSING_IDEMPOTENCY_KEY");
        assertCode(() -> transfers.transfer("k",
                new TransferRequest(alice.id(), bob.id(), 100, "eur")), "INVALID_CURRENCY");
    }

    @Test
    void rejectsCurrencyMismatch() {
        Account rupees = accounts.create("Ravi", "INR");
        assertCode(() -> transfers.transfer("k", request(alice, rupees, 100)), "CURRENCY_MISMATCH");
    }

    @Test
    void unknownAccountIsNotFound() {
        TransferRequest req = new TransferRequest(alice.id(), UUID.randomUUID(), 100, "EUR");
        assertCode(() -> transfers.transfer("k", req), "NOT_FOUND");
    }

    private static TransferRequest request(Account from, Account to, long amount) {
        return new TransferRequest(from.id(), to.id(), amount, "EUR");
    }

    private static void assertCode(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOf(ApiException.class).extracting("code").isEqualTo(code);
    }
}
