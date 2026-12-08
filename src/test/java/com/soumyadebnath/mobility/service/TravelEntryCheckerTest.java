package com.soumyadebnath.mobility.service;

import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TravelEntryCheckerTest {

    private final TravelEntryChecker checker = new TravelEntryChecker();

    @Test
    void normalCaseShortStayWithinLimit() {
        var assessment = checker.assess("sg", 30);

        assertEquals("SG", assessment.destinationCountry());
        assertEquals(30, assessment.durationDays());
        assertEquals(1, assessment.rulesChecked());
        assertEquals(2, assessment.nonDurationRulesSkipped());
        assertEquals(1, assessment.results().size());

        var result = assessment.results().get(0);
        assertEquals("SG-IRAS-TAX-EXPOSURE-003", result.ruleId());
        assertEquals(60.0, result.thresholdDays());
        assertTrue(result.withinLimit());
        assertTrue(result.sourceUrl().contains("iras.gov.sg"));
        assertFalse(result.checkedOn().isBlank());
    }

    @Test
    void emptyDestinationRejectedWithNextStep() {
        var blank = assertThrows(IllegalArgumentException.class, () -> checker.assess("  ", 30));
        assertTrue(blank.getMessage().contains("Next:"), blank.getMessage());

        var missing = assertThrows(IllegalArgumentException.class, () -> checker.assess(null, 30));
        assertTrue(missing.getMessage().contains("Next:"), missing.getMessage());
    }

    @Test
    void malformedCountryRejectedWithAvailablePacks() {
        var ex = assertThrows(IllegalArgumentException.class, () -> checker.assess("XX", 30));
        assertTrue(ex.getMessage().contains("SG"), ex.getMessage());
        assertTrue(ex.getMessage().contains("Next:"), ex.getMessage());
    }

    @Test
    void nonPositiveDurationRejected() {
        var zero = assertThrows(IllegalArgumentException.class, () -> checker.assess("SG", 0));
        assertTrue(zero.getMessage().contains("at least 1"), zero.getMessage());

        var negative = assertThrows(IllegalArgumentException.class, () -> checker.assess("SG", -5));
        assertTrue(negative.getMessage().contains("at least 1"), negative.getMessage());
    }

    @Test
    void boundaryAtThresholdDay() {
        var atLimit = checker.assess("SG", 60);
        assertTrue(atLimit.results().stream()
            .filter(r -> r.ruleId().equals("SG-IRAS-TAX-EXPOSURE-003"))
            .allMatch(TravelEntryChecker.DurationRuleResult::withinLimit));

        var overLimit = checker.assess("SG", 61);
        assertTrue(overLimit.results().stream()
            .filter(r -> r.ruleId().equals("SG-IRAS-TAX-EXPOSURE-003"))
            .allMatch(r -> !r.withinLimit()));
    }

    @Test
    void dependencyFailureWrappedWithClearError() {
        var failing = new CountryPackRegistry() {
            @Override
            public boolean isSupported(String countryCode) {
                return true;
            }

            @Override
            public List<CountryRule> getRules(String countryCode) {
                throw new RuntimeException("rules.json missing on disk");
            }
        };
        var checkerWithFailingPack = new TravelEntryChecker(failing);

        var ex = assertThrows(IllegalStateException.class, () -> checkerWithFailingPack.assess("SG", 30));
        assertTrue(ex.getMessage().contains("SG"), ex.getMessage());
        assertTrue(ex.getMessage().contains("Next:"), ex.getMessage());
        assertTrue(ex.getCause().getMessage().contains("missing on disk"));
    }

    @Test
    void propertyExceedancesAreMonotonicAndEveryResultIsSourced() {
        Set<String> previousExceeded = Set.of();
        for (int days : List.of(1, 30, 60, 61, 90, 183, 365)) {
            var assessment = checker.assess("NZ", days);
            for (var result : assessment.results()) {
                assertTrue(result.sourceUrl().startsWith("https://"), result.sourceUrl());
                assertFalse(result.checkedOn().isBlank());
            }
            Set<String> exceeded = new HashSet<>();
            assessment.results().stream()
                .filter(r -> !r.withinLimit())
                .forEach(r -> exceeded.add(r.ruleId()));
            assertTrue(exceeded.containsAll(previousExceeded),
                "exceeded rules shrank at " + days + " days: " + exceeded);
            previousExceeded = exceeded;
        }
        assertFalse(previousExceeded.isEmpty());
    }

    @Test
    void assessesEverySupportedPackDurationRule() {
        int totalDurationRules = 0;
        for (String country : new CountryPackRegistry().getSupportedCountries()) {
            var assessment = checker.assess(country, 30);
            assertTrue(assessment.rulesChecked() >= 1, country);
            totalDurationRules += assessment.rulesChecked();
        }
        assertEquals(13, totalDurationRules);
    }
}
