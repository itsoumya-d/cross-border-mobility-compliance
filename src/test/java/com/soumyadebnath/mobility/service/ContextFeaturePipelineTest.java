package com.soumyadebnath.mobility.service;

import com.soumyadebnath.mobility.model.Trip;
import com.soumyadebnath.mobility.service.ContextFeaturePipeline.ContextFeatureEvalSummary;
import com.soumyadebnath.mobility.service.ContextFeaturePipeline.ContextFeatureVector;
import com.soumyadebnath.mobility.service.ContextFeaturePipeline.FeatureSourceSnapshot;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContextFeaturePipelineTest {

    private final ContextFeaturePipeline pipeline = new ContextFeaturePipeline();

    private static Trip sampleTrip(int durationDays) {
        return new Trip("trip-sg-1", "emp-42", "IN", "SG", "Deployment", LocalDate.of(2026, 12, 10), durationDays, 12_000_000L);
    }

    @Test
    void normalCaseResolvesFreshContextFeaturesDeterministically() {
        FeatureSourceSnapshot snap = new FeatureSourceSnapshot(20, 1_764_800_000L, 300L);
        ContextFeatureVector vec = pipeline.resolveFeatures(sampleTrip(14), empId -> snap, 1_764_800_120L);
        assertEquals(34, vec.cumulativeDays365());
        assertEquals(149, vec.shortStayHeadroomDays());
        assertFalse(vec.stale());
        assertFalse(vec.peBoundaryExceeded());
        assertTrue(vec.contextScore() > 0 && vec.contextScore() <= 100);
    }

    @Test
    void emptyOrNullInputThrowsIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class,
            () -> pipeline.resolveFeatures(null, id -> new FeatureSourceSnapshot(0, 1_764_800_000L, 60L), 1_764_800_010L));
        assertThrows(IllegalArgumentException.class,
            () -> pipeline.evaluateEvalSuite(List.of()));
    }

    @Test
    void malformedOrOutOfRangeInputThrowsClearError() {
        assertThrows(IllegalArgumentException.class,
            () -> pipeline.resolveFeatures(sampleTrip(-1), id -> new FeatureSourceSnapshot(0, 1_764_800_000L, 60L), 1_764_800_010L));
        assertThrows(IllegalArgumentException.class,
            () -> pipeline.resolveFeatures(sampleTrip(10), id -> new FeatureSourceSnapshot(400, 1_764_800_000L, 60L), 1_764_800_010L));
        assertThrows(IllegalArgumentException.class,
            () -> pipeline.resolveFeatures(sampleTrip(10), id -> new FeatureSourceSnapshot(10, 1_764_800_100L, 60L), 1_764_800_050L));
    }

    @Test
    void boundaryValuesAt183DaysAndExactStalenessTtl() {
        FeatureSourceSnapshot atTtl = new FeatureSourceSnapshot(170, 1_764_800_000L, 300L);
        ContextFeatureVector boundaryFresh = pipeline.resolveFeatures(sampleTrip(13), id -> atTtl, 1_764_800_300L);
        assertEquals(183, boundaryFresh.cumulativeDays365());
        assertEquals(0, boundaryFresh.shortStayHeadroomDays());
        assertFalse(boundaryFresh.peBoundaryExceeded());
        assertFalse(boundaryFresh.stale());

        ContextFeatureVector overBoundaryStale = pipeline.resolveFeatures(sampleTrip(14), id -> atTtl, 1_764_800_301L);
        assertEquals(184, overBoundaryStale.cumulativeDays365());
        assertTrue(overBoundaryStale.peBoundaryExceeded());
        assertTrue(overBoundaryStale.stale());
    }

    @Test
    void dependencyFailureWrapsInIllegalStateException() {
        IllegalStateException err = assertThrows(
            IllegalStateException.class,
            () -> pipeline.resolveFeatures(sampleTrip(10), id -> {
                throw new RuntimeException("warehouse socket timeout");
            }, 1_764_800_050L)
        );
        assertTrue(err.getMessage().contains("Context source lookup failed"));
    }

    @Test
    void propertyInvariantAndTenCaseEvalSuiteReachTenOfTen() {
        ContextFeatureEvalSummary summary = pipeline.evaluateEvalSuite(ContextFeaturePipeline.DEFAULT_EVAL_CASES);
        assertEquals(10, summary.total());
        assertEquals(10, summary.passed());
        for (ContextFeatureVector v : summary.vectors()) {
            assertEquals(Math.max(0, 183 - v.cumulativeDays365()), v.shortStayHeadroomDays());
            assertTrue(v.contextScore() >= 0 && v.contextScore() <= 100);
        }
    }
}
