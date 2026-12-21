package com.soumyadebnath.mobility.compliance;

import com.soumyadebnath.mobility.compliance.ResilientCreditService.ChargeReceipt;
import com.soumyadebnath.mobility.compliance.ResilientCreditService.ChargeRequest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResilientCreditServiceTest {

    @Test
    void normalChargeDebitsBalanceAndReplaysIdempotently() {
        var svc = new ResilientCreditService();
        svc.initTenant("t1", 200);
        var req = new ChargeRequest("t1", "idem-1", 14, true, true, false); // 40+15+20=75

        ChargeReceipt first = svc.chargeTrip(req, null);
        ChargeReceipt replay = svc.chargeTrip(req, null);

        assertFalse(first.replayed());
        assertTrue(replay.replayed());
        assertEquals(75L, first.breakdown().totalCredits());
        assertEquals(125L, first.remainingBalance());
        assertEquals(125L, svc.getBalance("t1"));
        assertEquals(1L, svc.getVersion("t1"));
        assertEquals(1, svc.getAuditLog("t1").size());
        assertTrue(svc.verifyConservation("t1"));
    }

    @Test
    void emptyAndBlankInputsRejectedWithoutMutation() {
        var svc = new ResilientCreditService();
        svc.initTenant("t1", 100);

        assertThrows(IllegalArgumentException.class, () -> svc.chargeTrip(null, null));
        assertThrows(IllegalArgumentException.class,
                () -> svc.chargeTrip(new ChargeRequest("  ", "k1", 10, false, false, false), null));
        assertThrows(IllegalArgumentException.class,
                () -> svc.chargeTrip(new ChargeRequest("t1", "   ", 10, false, false, false), null));
        assertThrows(IllegalArgumentException.class, () -> svc.initTenant("", 10));
        assertEquals(100L, svc.getBalance("t1"));
        assertEquals(0L, svc.getVersion("t1"));
    }

    @Test
    void malformedDurationAndIdempotencyKeyConflictRejected() {
        var svc = new ResilientCreditService();
        svc.initTenant("t1", 200);

        assertThrows(IllegalArgumentException.class,
                () -> svc.chargeTrip(new ChargeRequest("t1", "k-zero", 0, false, false, false), null));
        assertThrows(IllegalArgumentException.class,
                () -> svc.chargeTrip(new ChargeRequest("t1", "k-over", 3651, false, false, false), null));

        svc.chargeTrip(new ChargeRequest("t1", "k-dup", 10, false, false, false), null);
        var conflict = assertThrows(IllegalStateException.class,
                () -> svc.chargeTrip(new ChargeRequest("t1", "k-dup", 120, true, false, false), null));
        assertTrue(conflict.getMessage().contains("IDEMPOTENCY_CONFLICT"));
        assertEquals(145L, svc.getBalance("t1"));
    }

    @Test
    void boundaryValuesHandleExactBalanceAndLongStaySurcharge() {
        var svc = new ResilientCreditService();
        // 91 days: 40 + 15 + 5(long-term) = 60 credits; 90 days: 55 credits
        svc.initTenant("t1", 115);

        ChargeReceipt r90 = svc.chargeTrip(new ChargeRequest("t1", "k-90", 90, false, false, false), null);
        assertEquals(55L, r90.breakdown().totalCredits());
        ChargeReceipt r91 = svc.chargeTrip(new ChargeRequest("t1", "k-91", 91, false, false, false), null);
        assertEquals(60L, r91.breakdown().totalCredits());
        assertEquals(0L, svc.getBalance("t1"));

        var insufficient = assertThrows(IllegalStateException.class,
                () -> svc.chargeTrip(new ChargeRequest("t1", "k-empty", 1, false, false, false), null));
        assertTrue(insufficient.getMessage().contains("INSUFFICIENT_CREDITS"));
        assertTrue(svc.verifyConservation("t1"));
    }

    @Test
    void persistFailureRollsBackStateAndSurfacesError() {
        var svc = new ResilientCreditService();
        svc.initTenant("t1", 100);
        var req = new ChargeRequest("t1", "k-retry", 10, false, false, false);

        var err = assertThrows(IllegalStateException.class, () -> svc.chargeTrip(req, c -> {
            throw new RuntimeException("db connection timeout");
        }));
        assertTrue(err.getMessage().contains("PERSIST_FAILED"));
        assertTrue(err.getMessage().contains("db connection timeout"));
        assertEquals(100L, svc.getBalance("t1"));
        assertEquals(0L, svc.getVersion("t1"));
        assertTrue(svc.getAuditLog("t1").isEmpty());

        // Safe retry with the same idempotency key succeeds once persistence recovers
        ChargeReceipt recovered = svc.chargeTrip(req, c -> {});
        assertFalse(recovered.replayed());
        assertEquals(45L, svc.getBalance("t1"));
        assertEquals(1L, svc.getVersion("t1"));
        assertTrue(svc.verifyConservation("t1"));
    }

    @Test
    void concurrentChargesPreserveConservationAndPreventDoubleDebits() throws Exception {
        var svc = new ResilientCreditService();
        svc.initTenant("t1", 550); // exactly 10 charges of 55 credits
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger freshDebits = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            // Threads 0..9 unique keys, threads 10..15 duplicate keys 0..5
            String key = "k-" + (i < 10 ? i : i - 10);
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                ChargeReceipt r = svc.chargeTrip(new ChargeRequest("t1", key, 10, false, false, false), null);
                if (!r.replayed()) {
                    freshDebits.incrementAndGet();
                }
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();

        assertEquals(10, freshDebits.get());
        assertEquals(0L, svc.getBalance("t1"));
        assertEquals(10L, svc.getVersion("t1"));
        assertTrue(svc.verifyConservation("t1"));
    }
}
