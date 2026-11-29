package com.soumyadebnath.mobility;

import com.soumyadebnath.mobility.model.Trip;
import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import com.soumyadebnath.mobility.service.ComplianceEngine;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UnitedStatesComplianceTest {

    private final ComplianceEngine engine = new ComplianceEngine();
    private final CountryPackRegistry registry = engine.getPackRegistry();

    @Test
    void testUSCBPESTAVisaWaiverLimit() {
        // Source: https://www.cbp.gov/travel/international-visitors/visa-waiver-program
        List<CountryRule> rules = registry.getRules("US");
        CountryRule estaRule = rules.stream()
            .filter(r -> r.id().equals("US-CBP-ESTA-DAYS-001"))
            .findFirst()
            .orElseThrow();

        assertEquals(90.0, estaRule.thresholdValue());
        assertEquals("https://www.cbp.gov/travel/international-visitors/visa-waiver-program", estaRule.sourceUrl());

        // Trip <= 90 days qualifies for ESTA Visa Waiver clearance
        Trip shortTrip = new Trip("t-us-1", "e-1", "DE", "US", "Client technical workshop", LocalDate.now().plusDays(20), 45, 8500000L);
        var shortSummary = engine.assess(shortTrip);
        assertTrue(shortSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("US_ESTA_WAIVER")));
        assertTrue(shortSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("US_B1_VISA_REVIEW")));

        // Trip > 90 days requires formal B-1/consular visa review
        Trip longTrip = new Trip("t-us-2", "e-2", "DE", "US", "Extended partner engineering", LocalDate.now().plusDays(20), 120, 8500000L);
        var longSummary = engine.assess(longTrip);
        assertTrue(longSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("US_B1_VISA_REVIEW")));
        assertTrue(longSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("US_ESTA_WAIVER")));
    }

    @Test
    void testUSIRSSubstantialPresenceTestTaxExposure() {
        // Source: https://www.irs.gov/individuals/international-taxpayers/substantial-presence-test
        List<CountryRule> rules = registry.getRules("US");
        CountryRule taxRule = rules.stream()
            .filter(r -> r.id().equals("US-IRS-SUBSTANTIAL-PRESENCE-002"))
            .findFirst()
            .orElseThrow();

        assertEquals(183.0, taxRule.thresholdValue());
        assertEquals("https://www.irs.gov/individuals/international-taxpayers/substantial-presence-test", taxRule.sourceUrl());

        // Trip <= 183 days satisfies short-term presence
        Trip nonResidentTrip = new Trip("t-us-3", "e-3", "FR", "US", "Q2 Architecture sprint", LocalDate.now().plusDays(15), 60, 9200000L);
        var nonResidentSummary = engine.assess(nonResidentTrip);
        assertTrue(nonResidentSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("US_IRS_EXEMPT")));
        assertTrue(nonResidentSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("US_IRS_TAX_REVIEW")));

        // Trip > 183 days triggers resident alien substantial presence review
        Trip residentTrip = new Trip("t-us-4", "e-4", "FR", "US", "Long-term solutions deployment", LocalDate.now().plusDays(15), 200, 9200000L);
        var residentSummary = engine.assess(residentTrip);
        assertTrue(residentSummary.nextActions().stream().anyMatch(a -> a.documentType().equals("US_IRS_TAX_REVIEW")));
        assertTrue(residentSummary.nextActions().stream().noneMatch(a -> a.documentType().equals("US_IRS_EXEMPT")));
    }

    @Test
    void testUSCISB1VisitorBusinessStayCeiling() {
        // Source: https://www.uscis.gov/working-in-the-united-states/temporary-visitors-for-business/b-1-temporary-business-visitor
        List<CountryRule> rules = registry.getRules("US");
        CountryRule b1Rule = rules.stream()
            .filter(r -> r.id().equals("US-USCIS-B1-VISITOR-STAY-003"))
            .findFirst()
            .orElseThrow();

        assertEquals(180.0, b1Rule.thresholdValue());
        assertEquals("https://www.uscis.gov/working-in-the-united-states/temporary-visitors-for-business/b-1-temporary-business-visitor", b1Rule.sourceUrl());
        assertEquals("immigration_business_visitor", b1Rule.category());
    }

    @Test
    void testUnsupportedCountryThrowsException() {
        assertThrows(IllegalArgumentException.class, () -> registry.getRules("ZZ"));
    }
}
