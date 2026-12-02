package com.soumyadebnath.mobility;

import com.soumyadebnath.mobility.model.Trip;
import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import com.soumyadebnath.mobility.service.ComplianceEngine;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NewZealandComplianceTest {

    private final ComplianceEngine engine = new ComplianceEngine();
    private final CountryPackRegistry registry = engine.getPackRegistry();

    @Test
    void testNewZealandBusinessVisitorAndAewvThreshold() {
        // Source: https://www.immigration.govt.nz/visas/business-visitor-visa/
        List<CountryRule> rules = registry.getRules("NZ");
        CountryRule visitorRule = rules.stream()
            .filter(r -> r.id().equals("NZ-INZ-BUSINESS-VISITOR-001"))
            .findFirst()
            .orElseThrow();

        assertEquals(90.0, visitorRule.thresholdValue());
        assertEquals("https://www.immigration.govt.nz/visas/business-visitor-visa/", visitorRule.sourceUrl());

        Trip shortTrip = new Trip("t-nz-1", "e-1", "AU", "NZ", "Enterprise systems discovery", LocalDate.now().plusDays(14), 30, 12000000L);
        var shortSummary = engine.assess(shortTrip);
        assertTrue(shortSummary.requiredDocuments().contains("New Zealand Mobility & Tax Compliance Dossier"));
        assertTrue(shortSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("NZ_BUSINESS_VISITOR")));
        assertTrue(shortSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("NZ_AEWV_SPONSORSHIP_REVIEW")));

        Trip extendedTrip = new Trip("t-nz-2", "e-2", "IN", "NZ", "Systems integration delivery", LocalDate.now().plusDays(14), 120, 12000000L);
        var extendedSummary = engine.assess(extendedTrip);
        assertTrue(extendedSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("NZ_AEWV_SPONSORSHIP_REVIEW")));
        assertTrue(extendedSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("NZ_BUSINESS_VISITOR")));
    }

    @Test
    void testNewZealandIrd92DayShortStayExemption() {
        // Source: https://www.ird.govt.nz/roles/non-residents/non-resident-employees
        List<CountryRule> rules = registry.getRules("NZ");
        CountryRule shortStayRule = rules.stream()
            .filter(r -> r.id().equals("NZ-IRD-92-DAY-EXEMPT-002"))
            .findFirst()
            .orElseThrow();

        assertEquals(92.0, shortStayRule.thresholdValue());
        assertEquals("https://www.ird.govt.nz/roles/non-residents/non-resident-employees", shortStayRule.sourceUrl());

        Trip exemptTrip = new Trip("t-nz-3", "e-3", "GB", "NZ", "Workflow automation sprint", LocalDate.now().plusDays(20), 92, 13000000L);
        var exemptSummary = engine.assess(exemptTrip);
        assertTrue(exemptSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("NZ_IRD_92_EXEMPT")));
        assertTrue(exemptSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("NZ_IRD_SHORT_STAY_REVIEW")));

        Trip reviewTrip = new Trip("t-nz-4", "e-4", "GB", "NZ", "Multi-quarter rollout", LocalDate.now().plusDays(20), 93, 13000000L);
        var reviewSummary = engine.assess(reviewTrip);
        assertTrue(reviewSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("NZ_IRD_SHORT_STAY_REVIEW")));
        assertTrue(reviewSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("NZ_IRD_92_EXEMPT")));
    }

    @Test
    void testNewZealandIrd183DayTaxResidency() {
        // Source: https://www.ird.govt.nz/international-tax/individuals/tax-residency-status-for-individuals
        List<CountryRule> rules = registry.getRules("NZ");
        CountryRule taxResRule = rules.stream()
            .filter(r -> r.id().equals("NZ-IRD-183-DAY-RESIDENT-003"))
            .findFirst()
            .orElseThrow();

        assertEquals(183.0, taxResRule.thresholdValue());
        assertEquals("https://www.ird.govt.nz/international-tax/individuals/tax-residency-status-for-individuals", taxResRule.sourceUrl());

        Trip boundaryTrip = new Trip("t-nz-5", "e-5", "SG", "NZ", "Compliance platform handover", LocalDate.now().plusDays(10), 183, 12500000L);
        var boundarySummary = engine.assess(boundaryTrip);
        assertTrue(boundarySummary.nextActions().stream().noneMatch(a -> a.documentType().equals("NZ_IRD_RESIDENCY_REVIEW")));

        Trip residentTrip = new Trip("t-nz-6", "e-6", "SG", "NZ", "Long-term engineering assignment", LocalDate.now().plusDays(10), 184, 12500000L);
        var residentSummary = engine.assess(residentTrip);
        assertTrue(residentSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("NZ_IRD_RESIDENCY_REVIEW")));
    }

    @Test
    void testUnknownCountryPackRejected() {
        assertThrows(IllegalArgumentException.class, () -> registry.getRules("XX"));
    }
}
