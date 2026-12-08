package com.soumyadebnath.mobility;

import com.soumyadebnath.mobility.model.Trip;
import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import com.soumyadebnath.mobility.service.ComplianceEngine;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UnitedKingdomComplianceTest {

    private final ComplianceEngine engine = new ComplianceEngine();
    private final CountryPackRegistry registry = engine.getPackRegistry();

    @Test
    void testUnknownCountryPackRejected() {
        assertThrows(IllegalArgumentException.class, () -> registry.getRules("ZZ"));
    }

    @Test
    void testStandardVisitor180DayBoundary() {
        // Source: https://www.gov.uk/standard-visitor
        List<CountryRule> rules = registry.getRules("GB");
        CountryRule visitorRule = rules.stream()
            .filter(r -> r.id().equals("GB-HO-STANDARD-VISITOR-180D-001"))
            .findFirst()
            .orElseThrow();

        assertEquals(180.0, visitorRule.thresholdValue());
        assertEquals("https://www.gov.uk/standard-visitor", visitorRule.sourceUrl());

        Trip visitAtLimit = new Trip("t-gb-1", "e-1", "US", "GB", "Architecture review", LocalDate.now().plusDays(14), 180, 9500000L);
        var limitSummary = engine.assess(visitAtLimit);
        assertTrue(limitSummary.requiredDocuments().contains("United Kingdom Mobility & UKVI Compliance Dossier"));
        assertTrue(limitSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("GB_STANDARD_VISITOR")));
        assertTrue(limitSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("GB_SKILLED_WORKER_REVIEW")));

        Trip visitOver = new Trip("t-gb-2", "e-2", "US", "GB", "Extended delivery", LocalDate.now().plusDays(14), 181, 9500000L);
        var overSummary = engine.assess(visitOver);
        assertTrue(overSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("GB_SKILLED_WORKER_REVIEW") && a.required()));
        assertTrue(overSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("GB_STANDARD_VISITOR")));
    }

    @Test
    void testSkilledWorkerBelow41700FloorFlagged() {
        // Source: https://www.gov.uk/skilled-worker-visa/your-job
        List<CountryRule> rules = registry.getRules("GB");
        CountryRule floorRule = rules.stream()
            .filter(r -> r.id().equals("GB-HO-SKILLED-WORKER-SALARY-002"))
            .findFirst()
            .orElseThrow();

        assertEquals(41700.0, floorRule.thresholdValue());
        assertEquals("https://www.gov.uk/skilled-worker-visa/your-job", floorRule.sourceUrl());

        Trip lowPay = new Trip("t-gb-3", "e-3", "IN", "GB", "Software engineering", LocalDate.now().plusDays(21), 200, 3900000L);
        var summary = engine.assess(lowPay);
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("GB_SKILLED_WORKER_REVIEW")));
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("GB_SKILLED_WORKER_SALARY_BELOW_FLOOR") && a.required()));
    }

    @Test
    void testSkilledWorkerMeets41700FloorCleared() {
        // Source: https://www.gov.uk/skilled-worker-visa/your-job
        Trip eligible = new Trip("t-gb-4", "e-4", "IN", "GB", "Cloud systems delivery", LocalDate.now().plusDays(21), 200, 4500000L);
        var summary = engine.assess(eligible);
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("GB_SKILLED_WORKER_REVIEW")));
        assertTrue(summary.nextActions().stream().noneMatch(a -> a.documentType().equals("GB_SKILLED_WORKER_SALARY_BELOW_FLOOR")));
    }

    @Test
    void testHmrcAutomatic183DayTaxResidencyTriggered() {
        // Source: https://www.gov.uk/tax-foreign-income/residence
        List<CountryRule> rules = registry.getRules("GB");
        CountryRule hmrcRule = rules.stream()
            .filter(r -> r.id().equals("GB-HMRC-SRT-AUTO-RESIDENT-183D-003"))
            .findFirst()
            .orElseThrow();

        assertEquals(183.0, hmrcRule.thresholdValue());
        assertEquals("https://www.gov.uk/tax-foreign-income/residence", hmrcRule.sourceUrl());

        Trip below183 = new Trip("t-gb-5", "e-5", "DE", "GB", "Security audit", LocalDate.now().plusDays(7), 182, 8500000L);
        assertTrue(engine.assess(below183).nextActions().stream().noneMatch(a -> a.documentType().equals("GB_HMRC_SRT_REVIEW")));

        Trip at183 = new Trip("t-gb-6", "e-6", "DE", "GB", "Security rollout", LocalDate.now().plusDays(7), 183, 8500000L);
        assertTrue(engine.assess(at183).nextActions().stream().anyMatch(a -> a.documentType().equals("GB_HMRC_SRT_REVIEW") && a.required()));
    }
}
