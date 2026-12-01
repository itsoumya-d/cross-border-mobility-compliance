package com.soumyadebnath.mobility;

import com.soumyadebnath.mobility.model.Trip;
import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import com.soumyadebnath.mobility.service.ComplianceEngine;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CanadaComplianceTest {

    private final ComplianceEngine engine = new ComplianceEngine();
    private final CountryPackRegistry registry = engine.getPackRegistry();

    @Test
    void testCanadaIRCCeTAStayLimit() {
        // Source: https://www.canada.ca/en/immigration-refugees-citizenship/services/visit-canada/eta.html
        List<CountryRule> rules = registry.getRules("CA");
        CountryRule etaRule = rules.stream()
            .filter(r -> r.id().equals("CA-IRCC-ETA-DAYS-001"))
            .findFirst()
            .orElseThrow();

        assertEquals(180.0, etaRule.thresholdValue());
        assertEquals("https://www.canada.ca/en/immigration-refugees-citizenship/services/visit-canada/eta.html", etaRule.sourceUrl());

        // Trip <= 180 days qualifies for eTA visitor clearance
        Trip shortTrip = new Trip("t-ca-1", "e-1", "DE", "CA", "Clinical AI integration workshop", LocalDate.now().plusDays(20), 45, 8500000L);
        var shortSummary = engine.assess(shortTrip);
        assertTrue(shortSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("CA_ETA_CLEARANCE")));
        assertTrue(shortSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("CA_WORK_PERMIT_REVIEW")));

        // Trip > 180 days triggers formal work permit review
        Trip longTrip = new Trip("t-ca-2", "e-2", "DE", "CA", "Extended software deployment", LocalDate.now().plusDays(20), 190, 8500000L);
        var longSummary = engine.assess(longTrip);
        assertTrue(longSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("CA_WORK_PERMIT_REVIEW")));
        assertTrue(longSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("CA_ETA_CLEARANCE")));
    }

    @Test
    void testCanadaCRADeemedTaxResidency() {
        // Source: https://www.canada.ca/en/revenue-agency/services/tax/international-non-residents/information-been-moved/determining-your-residency-status.html
        List<CountryRule> rules = registry.getRules("CA");
        CountryRule taxRule = rules.stream()
            .filter(r -> r.id().equals("CA-CRA-DEEMED-RESIDENT-002"))
            .findFirst()
            .orElseThrow();

        assertEquals(183.0, taxRule.thresholdValue());
        assertEquals("https://www.canada.ca/en/revenue-agency/services/tax/international-non-residents/information-been-moved/determining-your-residency-status.html", taxRule.sourceUrl());

        // Trip <= 183 days satisfies non-resident sojourner status
        Trip nonResidentTrip = new Trip("t-ca-3", "e-3", "FR", "CA", "Q3 Architecture sprint", LocalDate.now().plusDays(15), 90, 9200000L);
        var nonResidentSummary = engine.assess(nonResidentTrip);
        assertTrue(nonResidentSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("CA_CRA_NON_RESIDENT")));
        assertTrue(nonResidentSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("CA_CRA_DEEMED_RESIDENCY_REVIEW")));

        // Trip > 183 days triggers deemed resident tax exposure review
        Trip residentTrip = new Trip("t-ca-4", "e-4", "FR", "CA", "Year-long health tech migration", LocalDate.now().plusDays(15), 210, 9200000L);
        var residentSummary = engine.assess(residentTrip);
        assertTrue(residentSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("CA_CRA_DEEMED_RESIDENCY_REVIEW")));
        assertTrue(residentSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("CA_CRA_NON_RESIDENT")));
    }

    @Test
    void testCanadaIRPRBusinessVisitorRule() {
        // Source: https://www.canada.ca/en/immigration-refugees-citizenship/corporate/publications-manuals/operational-bulletins-manuals/temporary-residents/foreign-workers/work-without-permit/business-visitors.html
        List<CountryRule> rules = registry.getRules("CA");
        CountryRule bVisitorRule = rules.stream()
            .filter(r -> r.id().equals("CA-IRCC-BUSINESS-VISITOR-003"))
            .findFirst()
            .orElseThrow();

        assertEquals(180.0, bVisitorRule.thresholdValue());
        assertEquals("https://www.canada.ca/en/immigration-refugees-citizenship/corporate/publications-manuals/operational-bulletins-manuals/temporary-residents/foreign-workers/work-without-permit/business-visitors.html", bVisitorRule.sourceUrl());
        assertEquals("immigration_business_visitor", bVisitorRule.category());
    }
}
