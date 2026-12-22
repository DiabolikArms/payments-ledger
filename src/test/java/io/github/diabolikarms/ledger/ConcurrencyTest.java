package io.github.diabolikarms.ledger;

import io.github.diabolikarms.ledger.domain.ApiException;
import io.github.diabolikarms.ledger.domain.Models.Account;
import io.github.diabolikarms.ledger.domain.Models.TransferRequest;
import io.github.diabolikarms.ledger.service.AccountService;
import io.github.diabolikarms.ledger.service.TransferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Fires many transfers at once to prove the locking and idempotency rules hold under real contention. */
class ConcurrencyTest {

    private final AccountService accounts = new AccountService(TestDatabase.get());
    private final TransferService transfers = new TransferService(TestDatabase.get());

    private Account alice;
    private Account bob;

    @BeforeEach
    void setUp() {
        TestDatabase.reset();
        alice = accounts.deposit(accounts.create("Alice", "EUR").id(), 10_000);
        bob = accounts.deposit(accounts.create("Bob", "EUR").id(), 10_000);
    }

    @Test
    @Timeout(60)
    void parallelTransfersNeverOverdraw() throws Exception {
        // 50 requests of 500 each = 25,000 asked for, but Alice only has 10,000.
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        ConcurrencyTest.<Void>runConcurrently(50, i -> () -> {
            try {
                transfers.transfer("t-" + i, request(alice, bob, 500));
                succeeded.incrementAndGet();
            } catch (ApiException e) {
                assertThat(e.code()).isEqualTo("INSUFFICIENT_FUNDS");
                rejected.incrementAndGet();
            }
            return null;
        });

        assertThat(succeeded.get()).isEqualTo(20);
        assertThat(rejected.get()).isEqualTo(30);
        assertThat(accounts.get(alice.id()).balanceMinor()).isZero();
        assertThat(accounts.get(bob.id()).balanceMinor()).isEqualTo(20_000);
        assertBalanced();
    }

    @Test
    @Timeout(60)
    void opposingTransfersDoNotDeadlock() throws Exception {
        // Half go Alice to Bob, half Bob to Alice. Without ordered locking this deadlocks.
        ConcurrencyTest.<Void>runConcurrently(100, i -> () -> {
            if (i % 2 == 0) {
                transfers.transfer("t-" + i, request(alice, bob, 100));
            } else {
                transfers.transfer("t-" + i, request(bob, alice, 100));
            }
            return null;
        });

        assertThat(accounts.get(alice.id()).balanceMinor()).isEqualTo(10_000);
        assertThat(accounts.get(bob.id()).balanceMinor()).isEqualTo(10_000);
        assertBalanced();
    }

    @Test
    @Timeout(60)
    void racingRetriesWithSameKeyChargeOnlyOnce() throws Exception {
        List<UUID> transferIds = runConcurrently(20, i ->
                () -> transfers.transfer("same-key", request(alice, bob, 1_000)).transfer().id());

        assertThat(transferIds).containsOnly(transferIds.get(0));
        assertThat(accounts.get(alice.id()).balanceMinor()).isEqualTo(9_000);
        assertThat(accounts.get(bob.id()).balanceMinor()).isEqualTo(11_000);
        assertBalanced();
    }

    private void assertBalanced() {
        assertThat(accounts.isBalanced(alice.id())).isTrue();
        assertThat(accounts.isBalanced(bob.id())).isTrue();
    }

    /** Starts all tasks at the same instant and waits for every one to finish. */
    private static <T> List<T> runConcurrently(int count, TaskFactory<T> factory) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Callable<T> task = factory.create(i);
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface TaskFactory<T> {
        Callable<T> create(int index);
    }

    private static TransferRequest request(Account from, Account to, long amount) {
        return new TransferRequest(from.id(), to.id(), amount, "EUR");
    }
}
