package com.soumyadebnath.mobility.service;

import com.soumyadebnath.mobility.compliance.CreditLedger;
import com.soumyadebnath.mobility.model.ComplianceSummary;
import com.soumyadebnath.mobility.model.NextAction;
import com.soumyadebnath.mobility.model.Trip;
import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.packs.CountryRule;
import com.soumyadebnath.mobility.terminology.TerminologyMap;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Deterministic rule engine for cross-border mobility compliance.
 * Covers A1/CoC, Posted Worker Notification (PWN), Permanent Establishment
 * risk, visa/immigration, tax exposure, duty of care, and modular Country Packs (e.g. Singapore MOM/IRAS).
 */
@Service
public class ComplianceEngine {

    private static final Set<String> EU_PWN_DESTINATIONS = Set.of(
        "DE", "FR", "NL", "ES", "IT", "BE", "AT", "PL", "PT", "SE", "CH", "NO", "IE", "DK", "FI", "CZ", "HU", "LU", "BG", "HR", "RO", "SK", "SI", "LT", "LV", "EE", "MT", "CY", "GR", "GB"
    );

    private static final Set<String> VISA_DESTINATIONS = Set.of("US", "GB", "AE", "SG", "IN", "AU", "CA", "NZ");

    private final CountryPackRegistry packRegistry;

    public ComplianceEngine() {
        this(new CountryPackRegistry());
    }

    public ComplianceEngine(CountryPackRegistry packRegistry) {
        this.packRegistry = packRegistry;
    }

    public ComplianceSummary assess(Trip trip) {
        boolean pwnRequired = EU_PWN_DESTINATIONS.contains(trip.destinationCountry())
            && !trip.originCountry().equals(trip.destinationCountry());
        boolean a1Required = !trip.originCountry().equals(trip.destinationCountry());
        boolean visaRequired = VISA_DESTINATIONS.contains(trip.destinationCountry())
            && !trip.originCountry().equals(trip.destinationCountry());
        boolean peRisk = trip.durationDays() > 183;
        boolean taxRisk = trip.durationDays() > 90;

        List<String> docs = new ArrayList<>();
        List<NextAction> actions = new ArrayList<>();
        LocalDate start = trip.startDate() != null ? trip.startDate() : LocalDate.now();

        if (a1Required) {
            docs.add("A1 / Certificate of Coverage");
            actions.add(new NextAction(
                "Get your A1 certificate",
                "Your employer files an A1 form so you keep social security in your home country while abroad. You will receive a PDF copy.",
                "A1 cert",
                TerminologyMap.toWorkflexTerm("A1 cert"),
                "HR",
                start.minusDays(5),
                true,
                "A1"
            ));
        }
        if (pwnRequired) {
            docs.add("Posted Worker Notification");
            actions.add(new NextAction(
                "Confirm your posted-worker details",
                "The destination country needs the client/host address, start date and agreed salary before you start work. WorkFlex files this for you.",
                "PWN",
                TerminologyMap.toWorkflexTerm("PWN"),
                "TRAVELER",
                start.minusDays(5),
                true,
                "PWN"
            ));
        }
        if (visaRequired) {
            docs.add("ETA / visa clearance");
            actions.add(new NextAction(
                "Check visa or ETA requirements",
                "Confirm whether a visa or electronic travel authorisation is needed for your destination and nationality, and upload the approval once granted.",
                "Travel visa check",
                "Visa & immigration",
                "TRAVELER",
                start.minusDays(14),
                true,
                "VISA"
            ));
        }

        // Modular Country Pack Evaluation (Singapore MOM / IRAS)
        if ("SG".equalsIgnoreCase(trip.destinationCountry())) {
            List<CountryRule> sgRules = packRegistry.getRules("SG");
            docs.add("Singapore Mobility Compliance Dossier");

            // Evaluate IRAS 60-day rule
            if (trip.durationDays() <= 60) {
                actions.add(new NextAction(
                    "IRAS 60-day tax exemption clearance",
                    "Under IRAS rules (https://www.iras.gov.sg/taxes/individual-income-tax/basics-of-individual-income-tax/tax-residency-and-tax-rates/individual-income-tax-rates), short-term employment of 60 days or less is exempt from Singapore employment tax.",
                    "IRAS short-term exemption",
                    "Tax exemption",
                    "SYSTEM",
                    start,
                    false,
                    "IRAS_60_EXEMPT"
                ));
            } else {
                actions.add(new NextAction(
                    "IRAS non-resident tax withholding review",
                    "Stays exceeding 60 days are subject to IRAS non-resident tax at 15% flat or progressive rates (https://www.iras.gov.sg/taxes/individual-income-tax/basics-of-individual-income-tax/tax-residency-and-tax-rates/individual-income-tax-rates).",
                    "IRAS tax withholding",
                    "Wage tax",
                    "HR",
                    start.minusDays(14),
                    true,
                    "IRAS_TAX_REVIEW"
                ));
            }

            // Evaluate MOM EP Salary threshold (SGD 5,600/month)
            double monthlySalarySgd = (trip.annualSalaryCents() / 100.0) / 12.0;
            if (monthlySalarySgd < 5600.0) {
                actions.add(new NextAction(
                    "MOM Employment Pass salary shortfall review",
                    "Monthly salary of SGD " + Math.round(monthlySalarySgd) + " is below the MOM EP threshold of SGD 5,600 (https://www.mom.gov.sg/passes-and-permits/employment-pass/eligibility).",
                    "EP salary threshold",
                    "Visa & immigration",
                    "HR",
                    start.minusDays(30),
                    true,
                    "MOM_EP_SALARY"
                ));
            }

            // COMPASS Points Assessment
            actions.add(new NextAction(
                "MOM COMPASS framework points verification",
                "Verify candidate scores at least 40 points on COMPASS criteria (https://www.mom.gov.sg/passes-and-permits/employment-pass/eligibility/compass).",
                "COMPASS verification",
                "Visa & immigration",
                "HR",
                start.minusDays(21),
                true,
                "MOM_COMPASS"
            ));
        }

        // Modular Country Pack Evaluation (United States CBP / IRS / USCIS)
        if ("US".equalsIgnoreCase(trip.destinationCountry())) {
            List<CountryRule> usRules = packRegistry.getRules("US");
            docs.add("United States Mobility & Tax Compliance Dossier");

            // Evaluate CBP ESTA 90-day Visa Waiver rule
            if (trip.durationDays() <= 90) {
                actions.add(new NextAction(
                    "CBP ESTA visa waiver travel authorization",
                    "Under CBP rules (https://www.cbp.gov/travel/international-visitors/visa-waiver-program), eligible travelers under the Visa Waiver Program can visit the US for business/tourism up to 90 days without a visa.",
                    "ESTA clearance",
                    "Visa & immigration",
                    "TRAVELER",
                    start.minusDays(7),
                    false,
                    "US_ESTA_WAIVER"
                ));
            } else {
                actions.add(new NextAction(
                    "US consular visa / B-1 business visitor application",
                    "Stays exceeding 90 days cannot use the Visa Waiver Program and require a formal B-1 Business Visitor visa or employment authorization (https://www.uscis.gov/working-in-the-united-states/temporary-visitors-for-business/b-1-temporary-business-visitor).",
                    "B-1 visa review",
                    "Visa & immigration",
                    "HR",
                    start.minusDays(45),
                    true,
                    "US_B1_VISA_REVIEW"
                ));
            }

            // Evaluate IRS Substantial Presence Test (183-day threshold)
            if (trip.durationDays() > 183) {
                actions.add(new NextAction(
                    "IRS Substantial Presence Test residency review",
                    "A stay of " + trip.durationDays() + " days exceeds the 183-day threshold, creating US resident alien tax status under the IRS Substantial Presence Test (https://www.irs.gov/individuals/international-taxpayers/substantial-presence-test).",
                    "IRS substantial presence",
                    "Wage tax",
                    "HR",
                    start.minusDays(30),
                    true,
                    "US_IRS_TAX_REVIEW"
                ));
            } else {
                actions.add(new NextAction(
                    "IRS non-resident alien short-term status",
                    "Trip duration under 183 days satisfies short-term presence guidelines under the IRS Substantial Presence Test (https://www.irs.gov/individuals/international-taxpayers/substantial-presence-test).",
                    "IRS presence check",
                    "Tax exemption",
                    "SYSTEM",
                    start,
                    false,
                    "US_IRS_EXEMPT"
                ));
            }
        }

        // Modular Country Pack Evaluation (Canada IRCC / CRA)
        if ("CA".equalsIgnoreCase(trip.destinationCountry())) {
            List<CountryRule> caRules = packRegistry.getRules("CA");
            docs.add("Canada Mobility & Tax Compliance Dossier");

            // Evaluate IRCC eTA 180-day visitor stay rule
            if (trip.durationDays() <= 180) {
                actions.add(new NextAction(
                    "IRCC eTA travel authorization clearance",
                    "Under IRCC regulations (https://www.canada.ca/en/immigration-refugees-citizenship/services/visit-canada/eta.html), visa-exempt foreign nationals entering on an Electronic Travel Authorization can visit Canada for up to 180 days (6 months).",
                    "eTA clearance",
                    "Visa & immigration",
                    "TRAVELER",
                    start.minusDays(7),
                    false,
                    "CA_ETA_CLEARANCE"
                ));
            } else {
                actions.add(new NextAction(
                    "Canada formal work permit / consular visa application",
                    "Stays exceeding 180 days cannot rely on standard visitor status and require a formal work permit or consular visa review (https://www.canada.ca/en/immigration-refugees-citizenship/services/visit-canada/eta.html).",
                    "Work permit review",
                    "Visa & immigration",
                    "HR",
                    start.minusDays(45),
                    true,
                    "CA_WORK_PERMIT_REVIEW"
                ));
            }

            // Evaluate CRA Deemed Residency (183-day threshold)
            if (trip.durationDays() > 183) {
                actions.add(new NextAction(
                    "CRA Deemed Resident tax exposure review",
                    "A stay of " + trip.durationDays() + " days exceeds the 183-day threshold, creating Canadian deemed tax residency under Income Tax Act subsection 250(1)(a) (https://www.canada.ca/en/revenue-agency/services/tax/international-non-residents/information-been-moved/determining-your-residency-status.html).",
                    "CRA deemed residency",
                    "Wage tax",
                    "HR",
                    start.minusDays(30),
                    true,
                    "CA_CRA_DEEMED_RESIDENCY_REVIEW"
                ));
            } else {
                actions.add(new NextAction(
                    "CRA non-resident short-term sojourn status",
                    "Trip duration under 183 days satisfies non-resident sojourner guidelines under Canada Revenue Agency rules (https://www.canada.ca/en/revenue-agency/services/tax/international-non-residents/information-been-moved/determining-your-residency-status.html).",
                    "CRA non-resident check",
                    "Tax exemption",
                    "SYSTEM",
                    start,
                    false,
                    "CA_CRA_NON_RESIDENT"
                ));
            }
        }

        if ("NZ".equalsIgnoreCase(trip.destinationCountry())) {
            assessNewZealand(trip, start, docs, actions);
        }

        if ("NL".equalsIgnoreCase(trip.destinationCountry())) {
            assessNetherlands(trip, start, docs, actions);
        }

        if ("GB".equalsIgnoreCase(trip.destinationCountry())) {
            assessUnitedKingdom(trip, start, docs, actions);
        }

        if (peRisk) {
            actions.add(new NextAction(
                "Permanent-establishment review",
                "A stay over 183 days can create a taxable presence for your employer. HR and tax review this before approval.",
                "PE risk",
                "Permanent establishment risk",
                "HR",
                start.minusDays(30),
                taxRisk,
                "PE_REVIEW"
            ));
        }
        if (taxRisk) {
            docs.add("Tax exposure note");
            actions.add(new NextAction(
                "Review tax exposure",
                "Extended trips can affect wage tax. Your employer checks payroll treatment for the destination.",
                "Tax check",
                "Wage tax",
                "HR",
                start.minusDays(30),
                false,
                "TAX_NOTE"
            ));
        }
        actions.add(new NextAction(
            "Travel insurance & duty-of-care cover",
            "Your trip includes travel insurance and 24/7 emergency contact details. Save the SOS number offline.",
            "Travel insurance",
            TerminologyMap.toWorkflexTerm("Travel insurance"),
            "SYSTEM",
            start,
            false,
            "INSURANCE"
        ));

        boolean compliant = actions.stream().filter(NextAction::required).count() <= 3;
        var price = CreditLedger.price(trip.durationDays(), pwnRequired, a1Required, visaRequired);
        return new ComplianceSummary(trip.id(), compliant, docs, actions, price.totalCredits(), price.explanation());
    }

    public CountryPackRegistry getPackRegistry() {
        return packRegistry;
    }

    private void assessNewZealand(Trip trip, LocalDate start, List<String> docs, List<NextAction> actions) {
        List<CountryRule> nzRules = packRegistry.getRules("NZ");
        docs.add("New Zealand Mobility & Tax Compliance Dossier");

        double visitorLimit = ruleThreshold(nzRules, "NZ-INZ-BUSINESS-VISITOR-001");
        if (trip.durationDays() <= visitorLimit) {
            actions.add(new NextAction(
                "INZ Business Visitor Visa clearance",
                "Visits up to " + Math.round(visitorLimit) + " days (3 months in 1 year) for acceptable business reasons fall under INZ Business Visitor rules (https://www.immigration.govt.nz/visas/business-visitor-visa/).",
                "Business visitor clearance",
                "Visa & immigration",
                "TRAVELER",
                start.minusDays(7),
                false,
                "NZ_BUSINESS_VISITOR"
            ));
        } else {
            actions.add(new NextAction(
                "INZ Accredited Employer Work Visa (AEWV) sponsorship review",
                "Stays exceeding " + Math.round(visitorLimit) + " days require employer-sponsored work authorization such as the Accredited Employer Work Visa (https://www.immigration.govt.nz/visas/accredited-employer-work-visa/).",
                "AEWV sponsorship review",
                "Visa & immigration",
                "HR",
                start.minusDays(35),
                true,
                "NZ_AEWV_SPONSORSHIP_REVIEW"
            ));
        }

        double exemptLimit = ruleThreshold(nzRules, "NZ-IRD-92-DAY-EXEMPT-002");
        if (trip.durationDays() <= exemptLimit) {
            actions.add(new NextAction(
                "IRD 92-day non-resident employee exemption",
                "Non-resident employees present for up to " + Math.round(exemptLimit) + " days in any 12-month period for an overseas employer remain exempt under IRD short-stay rules (https://www.ird.govt.nz/roles/non-residents/non-resident-employees).",
                "IRD 92-day exemption",
                "Tax exemption",
                "SYSTEM",
                start,
                false,
                "NZ_IRD_92_EXEMPT"
            ));
        } else {
            actions.add(new NextAction(
                "IRD short-stay exemption exceeded review",
                "Presence exceeding " + Math.round(exemptLimit) + " days in a 12-month period requires Double Taxation Agreement or PAYE withholding review under IRD rules (https://www.ird.govt.nz/roles/non-residents/non-resident-employees).",
                "IRD withholding review",
                "Wage tax",
                "HR",
                start.minusDays(21),
                true,
                "NZ_IRD_SHORT_STAY_REVIEW"
            ));
        }

        double taxResLimit = ruleThreshold(nzRules, "NZ-IRD-183-DAY-RESIDENT-003");
        if (trip.durationDays() > taxResLimit) {
            actions.add(new NextAction(
                "IRD 183-day tax residency review",
                "Presence exceeding " + Math.round(taxResLimit) + " days in any 12-month period triggers New Zealand tax residency backdated to day one unless exempt as a non-resident visitor (https://www.ird.govt.nz/international-tax/individuals/tax-residency-status-for-individuals).",
                "IRD 183-day residency",
                "Wage tax",
                "HR",
                start.minusDays(30),
                true,
                "NZ_IRD_RESIDENCY_REVIEW"
            ));
        }
    }

    private void assessNetherlands(Trip trip, LocalDate start, List<String> docs, List<NextAction> actions) {
        List<CountryRule> nlRules = packRegistry.getRules("NL");
        docs.add("Netherlands Mobility & IND Compliance Dossier");

        double shortStayLimit = ruleThreshold(nlRules, "NL-MFA-SHORT-STAY-90D-001");
        if (trip.durationDays() <= shortStayLimit) {
            actions.add(new NextAction(
                "Netherlands short-stay clearance (<= " + Math.round(shortStayLimit) + " days)",
                "Stays of " + Math.round(shortStayLimit) + " days or less follow NetherlandsWorldwide short-stay rules (https://www.netherlandsworldwide.nl/visa-the-netherlands/visa-required).",
                "Short-stay clearance",
                "Visa & immigration",
                "TRAVELER",
                start.minusDays(14),
                false,
                "NL_SHORT_STAY"
            ));
        } else {
            actions.add(new NextAction(
                "IND Highly Skilled Migrant (HSM) sponsorship review",
                "Stays exceeding " + Math.round(shortStayLimit) + " days require an IND residence permit via a recognised sponsor (https://ind.nl/en/required-amounts-income-requirements).",
                "IND HSM sponsorship",
                "Visa & immigration",
                "HR",
                start.minusDays(35),
                true,
                "NL_HSM_SPONSORSHIP_REVIEW"
            ));
            double under30MonthlyFloor = ruleThreshold(nlRules, "NL-IND-HSM-UNDER30-SALARY-002");
            double adultMonthlyFloor = ruleThreshold(nlRules, "NL-IND-HSM-30PLUS-SALARY-003");
            if (trip.annualSalaryCents() > 0 && (trip.annualSalaryCents() / 1200.0) < under30MonthlyFloor) {
                actions.add(new NextAction(
                    "IND HSM salary floor check failed",
                    "Monthly gross SV salary is below the IND under-30 floor (EUR " + Math.round(under30MonthlyFloor) + "/mo; 30+ floor EUR " + Math.round(adultMonthlyFloor) + "/mo, valid 1 Jul 2026: https://ind.nl/en/required-amounts-income-requirements).",
                    "IND salary floor refusal",
                    "Wage tax",
                    "HR",
                    start.minusDays(35),
                    true,
                    "NL_HSM_SALARY_BELOW_FLOOR"
                ));
            }
        }

        if (EU_PWN_DESTINATIONS.contains(trip.originCountry()) && !"NL".equalsIgnoreCase(trip.originCountry())) {
            ruleThreshold(nlRules, "NL-SZW-POSTED-WORKERS-004");
            actions.add(new NextAction(
                "SZW Posted Workers online notification",
                "EU/EEA/Swiss employers must register posted workers before arrival on the Dutch government portal and the Dutch client must verify it (https://english.postedworkers.nl/topics/a/about-the-reporting-obligation).",
                "NL posted-worker notice",
                TerminologyMap.toWorkflexTerm("PWN"),
                "HR",
                start.minusDays(5),
                true,
                "NL_POSTED_WORKERS_NOTIFY"
            ));
        }
    }

    private void assessUnitedKingdom(Trip trip, LocalDate start, List<String> docs, List<NextAction> actions) {
        List<CountryRule> gbRules = packRegistry.getRules("GB");
        docs.add("United Kingdom Mobility & UKVI Compliance Dossier");

        double visitorLimit = ruleThreshold(gbRules, "GB-HO-STANDARD-VISITOR-180D-001");
        if (trip.durationDays() <= visitorLimit) {
            actions.add(new NextAction(
                "UK Standard Visitor permitted business stay",
                "Visits up to " + Math.round(visitorLimit) + " days (6 months) are limited to permitted business activities (meetings, interviews) and do not allow UK work (https://www.gov.uk/standard-visitor).",
                "UK visitor clearance",
                "Visa & immigration",
                "TRAVELER",
                start.minusDays(14),
                false,
                "GB_STANDARD_VISITOR"
            ));
        } else {
            actions.add(new NextAction(
                "UK Skilled Worker sponsorship review",
                "Stays exceeding " + Math.round(visitorLimit) + " days or performing productive work require licensed Skilled Worker sponsorship (https://www.gov.uk/skilled-worker-visa/your-job).",
                "UK Skilled Worker review",
                "Visa & immigration",
                "HR",
                start.minusDays(35),
                true,
                "GB_SKILLED_WORKER_REVIEW"
            ));
            double annualFloorGbp = ruleThreshold(gbRules, "GB-HO-SKILLED-WORKER-SALARY-002");
            if (trip.annualSalaryCents() > 0 && (trip.annualSalaryCents() / 100.0) < annualFloorGbp) {
                actions.add(new NextAction(
                    "UK Skilled Worker salary floor check failed",
                    "Annual salary is below the Home Office general Skilled Worker floor of GBP " + Math.round(annualFloorGbp) + " (https://www.gov.uk/skilled-worker-visa/your-job).",
                    "UK salary floor refusal",
                    "Wage tax",
                    "HR",
                    start.minusDays(35),
                    true,
                    "GB_SKILLED_WORKER_SALARY_BELOW_FLOOR"
                ));
            }
        }

        double hmrcLimit = ruleThreshold(gbRules, "GB-HMRC-SRT-AUTO-RESIDENT-183D-003");
        if (trip.durationDays() >= hmrcLimit) {
            actions.add(new NextAction(
                "HMRC 183-day Statutory Residence Test review",
                "Spending " + Math.round(hmrcLimit) + " or more days in the UK triggers automatic UK tax residence under HMRC rules (https://www.gov.uk/tax-foreign-income/residence).",
                "HMRC 183-day residency",
                "Wage tax",
                "HR",
                start.minusDays(30),
                true,
                "GB_HMRC_SRT_REVIEW"
            ));
        }
    }

    private static double ruleThreshold(List<CountryRule> rules, String ruleId) {
        return rules.stream()
            .filter(r -> ruleId.equals(r.id()))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Missing required rule: " + ruleId))
            .thresholdValue();
    }
}
