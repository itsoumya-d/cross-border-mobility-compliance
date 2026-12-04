package com.soumyadebnath.mobility.service;

import com.soumyadebnath.mobility.model.Trip;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Deterministic real-time feature resolution pipeline computing online/offline
 * compliance context vectors with freshness SLAs and fixed evaluation checks.
 */
@Service
public class ContextFeaturePipeline {

    public static final int PE_DAY_LIMIT = 183;

    public record FeatureSourceSnapshot(int priorDays365, long updatedAtEpochSeconds, long maxStalenessSeconds) {}

    public record ContextFeatureVector(
        String employeeId,
        String destinationCountry,
        int cumulativeDays365,
        int shortStayHeadroomDays,
        long stalenessSeconds,
        boolean stale,
        boolean peBoundaryExceeded,
        int contextScore
    ) {}

    public record ContextEvalCase(
        String id,
        Trip trip,
        FeatureSourceSnapshot snapshot,
        long nowEpochSeconds,
        boolean expectedStale,
        boolean expectedPeExceeded
    ) {}

    public record ContextFeatureEvalSummary(int total, int passed, List<ContextFeatureVector> vectors) {}

    public static final List<ContextEvalCase> DEFAULT_EVAL_CASES = List.of(
        evalCase("c01-fresh-sg-14d", "SG", 14, 20, 120L, 300L, false, false),
        evalCase("c02-fresh-de-30d", "DE", 30, 10, 60L, 300L, false, false),
        evalCase("c03-boundary-183d", "SG", 13, 170, 300L, 300L, false, false),
        evalCase("c04-over-184d-pe", "NL", 14, 170, 60L, 300L, false, true),
        evalCase("c05-stale-301s", "SG", 14, 20, 301L, 300L, true, false),
        evalCase("c06-stale-and-pe", "US", 40, 160, 900L, 300L, true, true),
        evalCase("c07-zero-prior-0d", "SG", 0, 0, 0L, 60L, false, false),
        evalCase("c08-high-prior-stale", "NZ", 5, 180, 120L, 60L, true, true),
        evalCase("c09-ca-100d-fresh", "CA", 100, 50, 45L, 120L, false, false),
        evalCase("c10-sg-90d-exact", "SG", 90, 93, 10L, 60L, false, false)
    );

    private static ContextEvalCase evalCase(
        String id, String dest, int days, int prior, long ageSec, long ttlSec, boolean expStale, boolean expPe
    ) {
        long updated = 1_764_800_000L;
        Trip t = new Trip(id, "emp-" + id, "IN", dest, "Assignment", LocalDate.of(2026, 12, 10), days, 10_000_000L);
        return new ContextEvalCase(id, t, new FeatureSourceSnapshot(prior, updated, ttlSec), updated + ageSec, expStale, expPe);
    }

    public ContextFeatureVector resolveFeatures(
        Trip trip,
        Function<String, FeatureSourceSnapshot> sourceResolver,
        long nowEpochSeconds
    ) {
        if (trip == null) {
            throw new IllegalArgumentException("trip must not be null");
        }
        if (sourceResolver == null) {
            throw new IllegalArgumentException("sourceResolver must not be null");
        }
        if (trip.durationDays() < 0) {
            throw new IllegalArgumentException("trip.durationDays must be >= 0");
        }
        if (trip.destinationCountry() == null || trip.destinationCountry().isBlank()) {
            throw new IllegalArgumentException("trip.destinationCountry must be non-blank");
        }

        final FeatureSourceSnapshot snap;
        try {
            snap = sourceResolver.apply(trip.employeeId());
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Context source lookup failed for employee " + trip.employeeId() + ": " + ex.getMessage(), ex);
        }
        if (snap == null) {
            throw new IllegalStateException("Context source lookup failed: resolver returned null");
        }
        if (snap.priorDays365() < 0 || snap.priorDays365() > 365) {
            throw new IllegalArgumentException("snapshot.priorDays365 must be in [0, 365]");
        }
        if (snap.maxStalenessSeconds() <= 0 || snap.updatedAtEpochSeconds() <= 0 || nowEpochSeconds < snap.updatedAtEpochSeconds()) {
            throw new IllegalArgumentException("Invalid snapshot timestamp or staleness SLA");
        }

        int cumulative = snap.priorDays365() + trip.durationDays();
        int headroom = Math.max(0, PE_DAY_LIMIT - cumulative);
        long age = nowEpochSeconds - snap.updatedAtEpochSeconds();
        boolean stale = age > snap.maxStalenessSeconds();
        boolean peExceeded = cumulative > PE_DAY_LIMIT;

        int score = 100 - (stale ? 35 : 0) - (peExceeded ? 40 : 0);
        score = Math.max(0, Math.min(100, score));

        return new ContextFeatureVector(
            trip.employeeId(),
            trip.destinationCountry(),
            cumulative,
            headroom,
            age,
            stale,
            peExceeded,
            score
        );
    }

    public ContextFeatureEvalSummary evaluateEvalSuite(List<ContextEvalCase> cases) {
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("Eval cases list must be non-empty");
        }
        int passed = 0;
        List<ContextFeatureVector> out = new ArrayList<>(cases.size());
        for (ContextEvalCase c : cases) {
            ContextFeatureVector vec = resolveFeatures(c.trip(), id -> c.snapshot(), c.nowEpochSeconds());
            out.add(vec);
            if (vec.stale() == c.expectedStale() && vec.peBoundaryExceeded() == c.expectedPeExceeded()) {
                passed++;
            }
        }
        return new ContextFeatureEvalSummary(cases.size(), passed, out);
    }
}
