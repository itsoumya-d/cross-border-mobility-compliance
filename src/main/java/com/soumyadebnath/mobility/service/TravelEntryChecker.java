package com.soumyadebnath.mobility.service;

import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Travel entry requirement checker over the country packs.
 *
 * For a destination and a stay length in days, it evaluates every
 * duration-based rule in that country's pack (visitor limits, visa-waiver
 * stays, tax-presence day thresholds) and reports, per rule, whether the
 * stay is within the limit -- together with the rule's official source and
 * checked-on date. Rules whose metric is not measured in days (monthly
 * salary floors, COMPASS points, notification duties) are counted as
 * skipped, never silently compared against a day count.
 */
@Service
public class TravelEntryChecker {

    public record DurationRuleResult(
        String ruleId,
        String decision,
        String metric,
        double thresholdDays,
        boolean withinLimit,
        String sourceUrl,
        String checkedOn
    ) {}

    public record TravelEntryAssessment(
        String destinationCountry,
        int durationDays,
        List<DurationRuleResult> results,
        int rulesChecked,
        int nonDurationRulesSkipped
    ) {}

    private final CountryPackRegistry packRegistry;

    public TravelEntryChecker() {
        this(new CountryPackRegistry());
    }

    public TravelEntryChecker(CountryPackRegistry packRegistry) {
        this.packRegistry = packRegistry;
    }

    public TravelEntryAssessment assess(String destinationCountry, int durationDays) {
        if (destinationCountry == null || destinationCountry.isBlank()) {
            throw new IllegalArgumentException(
                "Destination country is required. Next: pass a two-letter country code such as \"SG\".");
        }
        if (durationDays < 1) {
            throw new IllegalArgumentException(
                "Trip duration must be at least 1 day (got " + durationDays
                    + "). Next: pass the stay length in days, e.g. 30.");
        }

        String destination = destinationCountry.trim().toUpperCase(Locale.ROOT);
        if (!packRegistry.isSupported(destination)) {
            List<String> supported = packRegistry.getSupportedCountries().stream().sorted().toList();
            throw new IllegalArgumentException(
                "Unsupported country pack: " + destinationCountry + ". Available packs: " + supported
                    + ". Next: use one of the supported country codes.");
        }

        List<CountryRule> rules;
        try {
            rules = packRegistry.getRules(destination);
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                "Could not load travel-entry rules for " + destination
                    + ". Next: check the country pack file packs/"
                    + destination.toLowerCase(Locale.ROOT) + "/rules.json is present and retry. Cause: "
                    + e.getMessage(),
                e);
        }

        List<DurationRuleResult> results = rules.stream()
            .filter(rule -> rule.metric() != null
                && rule.metric().toLowerCase(Locale.ROOT).contains("day"))
            .sorted(Comparator.comparing(CountryRule::id))
            .map(rule -> new DurationRuleResult(
                rule.id(),
                rule.decision(),
                rule.metric(),
                rule.thresholdValue(),
                durationDays <= rule.thresholdValue(),
                rule.sourceUrl(),
                rule.checkedOn()))
            .toList();

        return new TravelEntryAssessment(
            destination,
            durationDays,
            results,
            results.size(),
            rules.size() - results.size());
    }
}
