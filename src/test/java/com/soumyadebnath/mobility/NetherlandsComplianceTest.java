package com.soumyadebnath.mobility;

import com.soumyadebnath.mobility.model.Trip;
import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import com.soumyadebnath.mobility.service.ComplianceEngine;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NetherlandsComplianceTest {

    private final ComplianceEngine engine = new ComplianceEngine();
    private final CountryPackRegistry registry = engine.getPackRegistry();

    @Test
    void testUnknownCountryPackRejected() {
        assertThrows(IllegalArgumentException.class, () -> registry.getRules("ZZ"));
    }

    @Test
    void testLongStayBelowIndUnder30FloorRefused() {
        // Source: https://ind.nl/en/required-amounts-income-requirements
        List<CountryRule> rules = registry.getRules("NL");
        CountryRule under30 = rules.stream()
            .filter(r -> r.id().equals("NL-IND-HSM-UNDER30-SALARY-002"))
            .findFirst()
            .orElseThrow();

        assertEquals(4357.0, under30.thresholdValue());
        assertEquals("https://ind.nl/en/required-amounts-income-requirements", under30.sourceUrl());

        Trip lowPay = new Trip("t-nl-1", "e-1", "IN", "NL", "Platform integration", LocalDate.now().plusDays(14), 120, 4800000L);
        var summary = engine.assess(lowPay);
        assertTrue(summary.requiredDocuments().contains("Netherlands Mobility & IND Compliance Dossier"));
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("NL_HSM_SPONSORSHIP_REVIEW")));
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("NL_HSM_SALARY_BELOW_FLOOR") && a.required()));
    }

    @Test
    void testShortStay90DayBoundaryAndClearance() {
        // Source: https://www.netherlandsworldwide.nl/visa-the-netherlands/visa-required
        List<CountryRule> rules = registry.getRules("NL");
        CountryRule shortStayRule = rules.stream()
            .filter(r -> r.id().equals("NL-MFA-SHORT-STAY-90D-001"))
            .findFirst()
            .orElseThrow();

        assertEquals(90.0, shortStayRule.thresholdValue());
        assertEquals("https://www.netherlandsworldwide.nl/visa-the-netherlands/visa-required", shortStayRule.sourceUrl());

        Trip shortTrip = new Trip("t-nl-2", "e-2", "US", "NL", "Architecture workshop", LocalDate.now().plusDays(10), 90, 9000000L);
        var shortSummary = engine.assess(shortTrip);
        assertTrue(shortSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("NL_SHORT_STAY")));
        assertTrue(shortSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("NL_HSM_SPONSORSHIP_REVIEW")));

        Trip boundaryOver = new Trip("t-nl-3", "e-3", "US", "NL", "Engineering assignment", LocalDate.now().plusDays(10), 91, 9000000L);
        var overSummary = engine.assess(boundaryOver);
        assertTrue(overSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("NL_HSM_SPONSORSHIP_REVIEW")));
        assertTrue(overSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("NL_SHORT_STAY")));
    }

    @Test
    void testLongStayMeetsInd30PlusSalaryThreshold() {
        // Source: https://ind.nl/en/required-amounts-income-requirements
        List<CountryRule> rules = registry.getRules("NL");
        CountryRule adultHsm = rules.stream()
            .filter(r -> r.id().equals("NL-IND-HSM-30PLUS-SALARY-003"))
            .findFirst()
            .orElseThrow();

        assertEquals(5942.0, adultHsm.thresholdValue());
        assertEquals("https://ind.nl/en/required-amounts-income-requirements", adultHsm.sourceUrl());

        Trip eligible = new Trip("t-nl-4", "e-4", "IN", "NL", "Cloud platform delivery", LocalDate.now().plusDays(21), 180, 7200000L);
        var summary = engine.assess(eligible);
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("NL_HSM_SPONSORSHIP_REVIEW")));
        assertTrue(summary.nextActions().stream().noneMatch(a -> a.documentType().equals("NL_HSM_SALARY_BELOW_FLOOR")));
    }

    @Test
    void testEuOriginTriggersPostedWorkersNotification() {
        // Source: https://english.postedworkers.nl/topics/a/about-the-reporting-obligation
        List<CountryRule> rules = registry.getRules("NL");
        CountryRule pwnRule = rules.stream()
            .filter(r -> r.id().equals("NL-SZW-POSTED-WORKERS-004"))
            .findFirst()
            .orElseThrow();

        assertEquals(1.0, pwnRule.thresholdValue());
        assertEquals("https://english.postedworkers.nl/topics/a/about-the-reporting-obligation", pwnRule.sourceUrl());

        Trip euTrip = new Trip("t-nl-5", "e-5", "DE", "NL", "Field engineering support", LocalDate.now().plusDays(7), 14, 7500000L);
        var summary = engine.assess(euTrip);
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("NL_POSTED_WORKERS_NOTIFY") && a.required()));
        assertTrue(summary.nextActions().stream().anyMatch(a -> a.documentType().equals("PWN")));
    }
}
