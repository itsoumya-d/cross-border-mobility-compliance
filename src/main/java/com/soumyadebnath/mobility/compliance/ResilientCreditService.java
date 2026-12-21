package com.soumyadebnath.mobility.compliance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread-safe, idempotent, rollback-safe credit charging service over {@link CreditLedger}.
 * Prevents race conditions, double charges, partial state mutation on persistence failure,
 * and swallowed exceptions.
 */
public final class ResilientCreditService {

    public record ChargeRequest(
            String tenantId,
            String idempotencyKey,
            int durationDays,
            boolean pwnRequired,
            boolean a1Required,
            boolean visaRequired
    ) {
        String fingerprint() {
            return durationDays + ":" + pwnRequired + ":" + a1Required + ":" + visaRequired;
        }
    }

    public record LedgerEntry(
            long version,
            String idempotencyKey,
            long beforeBalance,
            long delta,
            long afterBalance,
            String explanation
    ) {}

    public record ChargeReceipt(
            String tenantId,
            String idempotencyKey,
            long version,
            CreditLedger.Breakdown breakdown,
            long remainingBalance,
            boolean replayed
    ) {}

    @FunctionalInterface
    public interface PersistHook {
        void persist(ChargeReceipt candidate) throws Exception;
    }

    private static final class TenantState {
        final ReentrantLock lock = new ReentrantLock();
        final long initialBalance;
        long balance;
        long version;
        final Map<String, String> keyFingerprints = new HashMap<>();
        final Map<String, ChargeReceipt> receipts = new HashMap<>();
        final List<LedgerEntry> auditLog = new ArrayList<>();

        TenantState(long initialBalance) {
            this.initialBalance = initialBalance;
            this.balance = initialBalance;
            this.version = 0L;
        }
    }

    public static final int MAX_DURATION_DAYS = 3650;

    private final ConcurrentHashMap<String, TenantState> tenants = new ConcurrentHashMap<>();

    public void initTenant(String tenantId, long initialCredits) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("INVALID_INPUT: tenantId must be non-blank");
        }
        if (initialCredits < 0) {
            throw new IllegalArgumentException("INVALID_INPUT: initialCredits must be >= 0");
        }
        if (tenants.putIfAbsent(tenantId, new TenantState(initialCredits)) != null) {
            throw new IllegalStateException("TENANT_EXISTS: tenant already initialized: " + tenantId);
        }
    }

    public ChargeReceipt chargeTrip(ChargeRequest request, PersistHook persistHook) {
        validate(request);
        TenantState state = requireTenant(request.tenantId());
        String key = request.idempotencyKey().trim();
        String fingerprint = request.fingerprint();

        state.lock.lock();
        try {
            ChargeReceipt existing = state.receipts.get(key);
            if (existing != null) {
                if (!state.keyFingerprints.get(key).equals(fingerprint)) {
                    throw new IllegalStateException("IDEMPOTENCY_CONFLICT: key reused with different payload: " + key);
                }
                return new ChargeReceipt(
                        existing.tenantId(), existing.idempotencyKey(), existing.version(),
                        existing.breakdown(), existing.remainingBalance(), true
                );
            }

            CreditLedger.Breakdown breakdown = CreditLedger.price(
                    request.durationDays(), request.pwnRequired(), request.a1Required(), request.visaRequired()
            );
            long amount = breakdown.totalCredits();
            if (state.balance < amount) {
                throw new IllegalStateException(
                        "INSUFFICIENT_CREDITS: need " + amount + " but have " + state.balance
                );
            }

            long before = state.balance;
            long nextBalance = Math.subtractExact(before, amount);
            long nextVersion = state.version + 1L;
            ChargeReceipt candidate = new ChargeReceipt(
                    request.tenantId(), key, nextVersion, breakdown, nextBalance, false
            );

            // Transaction boundary: invoke persistence BEFORE mutating in-memory state.
            if (persistHook != null) {
                try {
                    persistHook.persist(candidate);
                } catch (Exception ex) {
                    throw new IllegalStateException(
                            "PERSIST_FAILED: transaction rolled back for key " + key + ": " + ex.getMessage(), ex
                    );
                }
            }

            state.balance = nextBalance;
            state.version = nextVersion;
            state.keyFingerprints.put(key, fingerprint);
            state.receipts.put(key, candidate);
            state.auditLog.add(new LedgerEntry(nextVersion, key, before, -amount, nextBalance, breakdown.explanation()));
            return candidate;
        } finally {
            state.lock.unlock();
        }
    }

    public long getBalance(String tenantId) {
        TenantState state = requireTenant(tenantId);
        state.lock.lock();
        try {
            return state.balance;
        } finally {
            state.lock.unlock();
        }
    }

    public long getVersion(String tenantId) {
        TenantState state = requireTenant(tenantId);
        state.lock.lock();
        try {
            return state.version;
        } finally {
            state.lock.unlock();
        }
    }

    public List<LedgerEntry> getAuditLog(String tenantId) {
        TenantState state = requireTenant(tenantId);
        state.lock.lock();
        try {
            return Collections.unmodifiableList(new ArrayList<>(state.auditLog));
        } finally {
            state.lock.unlock();
        }
    }

    public boolean verifyConservation(String tenantId) {
        TenantState state = requireTenant(tenantId);
        state.lock.lock();
        try {
            long expected = state.initialBalance;
            for (LedgerEntry entry : state.auditLog) {
                expected += entry.delta();
            }
            return expected == state.balance && state.balance >= 0 && state.auditLog.size() == state.version;
        } finally {
            state.lock.unlock();
        }
    }

    private TenantState requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("INVALID_INPUT: tenantId must be non-blank");
        }
        TenantState state = tenants.get(tenantId);
        if (state == null) {
            throw new IllegalArgumentException("UNKNOWN_TENANT: " + tenantId);
        }
        return state;
    }

    private static void validate(ChargeRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("INVALID_INPUT: request is required");
        }
        if (req.tenantId() == null || req.tenantId().isBlank()) {
            throw new IllegalArgumentException("INVALID_INPUT: tenantId must be non-blank");
        }
        if (req.idempotencyKey() == null || req.idempotencyKey().isBlank()) {
            throw new IllegalArgumentException("INVALID_INPUT: idempotencyKey must be non-blank");
        }
        if (req.durationDays() < 1 || req.durationDays() > MAX_DURATION_DAYS) {
            throw new IllegalArgumentException(
                    "INVALID_INPUT: durationDays must be in [1, " + MAX_DURATION_DAYS + "]"
            );
        }
    }
}
