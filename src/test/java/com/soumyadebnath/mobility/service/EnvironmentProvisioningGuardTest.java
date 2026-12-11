package com.soumyadebnath.mobility.service;

import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import com.soumyadebnath.mobility.service.EnvironmentProvisioningGuard.Action;
import com.soumyadebnath.mobility.service.EnvironmentProvisioningGuard.EnvironmentSpec;
import com.soumyadebnath.mobility.service.EnvironmentProvisioningGuard.ModuleTemplate;
import com.soumyadebnath.mobility.service.EnvironmentProvisioningGuard.Tier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class EnvironmentProvisioningGuardTest {

    private final CountryPackRegistry registry = new CountryPackRegistry();
    private final EnvironmentProvisioningGuard guard = new EnvironmentProvisioningGuard(registry);

    private static Function<String, ModuleTemplate> standardCatalog() {
        Map<String, ModuleTemplate> mods = Map.of(
            "vpc-core", new ModuleTemplate("vpc-core", "1.4.0", false, 2),
            "kms-vault", new ModuleTemplate("kms-vault", "2.1.0", false, 4),
            "legacy-ingress", new ModuleTemplate("legacy-ingress", "0.9.0", true, 1)
        );
        return mods::get;
    }

    @Test
    void plansDriftUpdatesAndNoopsForCompliantProdEnvironment() {
        var spec = new EnvironmentSpec(
            "sg-payments-core", Tier.PROD, "sg", 3, 16, true,
            List.of("vpc-core", "kms-vault"),
            Map.of("vpc-core", "1.4.0", "kms-vault", "2.0.0")
        );
        var plan = guard.plan(spec, standardCatalog());

        assertTrue(plan.approved());
        assertTrue(plan.violations().isEmpty());
        assertEquals("SG", plan.residencyCountry());
        assertTrue(plan.packRuleCount() > 0);
        assertEquals(64, plan.configDigestSha256().length());
        assertEquals(Action.NOOP, plan.changes().get(0).action());
        assertEquals(Action.UPDATE, plan.changes().get(1).action());
    }

    @Test
    void enforcesExactProdReplicaAndCpuBoundaries() {
        var exactOk = new EnvironmentSpec("prod-ok", Tier.PROD, "SG", 2, 64, true, List.of("kms-vault"), Map.of());
        var oneTooFew = new EnvironmentSpec("prod-low", Tier.PROD, "SG", 1, 64, true, List.of("kms-vault"), Map.of());
        var oneTooHighCpu = new EnvironmentSpec("prod-cpu", Tier.PROD, "SG", 2, 65, true, List.of("kms-vault"), Map.of());

        assertTrue(guard.plan(exactOk, standardCatalog()).approved());

        var lowPlan = guard.plan(oneTooFew, standardCatalog());
        assertFalse(lowPlan.approved());
        assertTrue(lowPlan.violations().contains("PROD_REQUIRES_MULTI_REPLICA"));
        assertEquals(Action.BLOCKED, lowPlan.changes().get(0).action());

        var highPlan = guard.plan(oneTooHighCpu, standardCatalog());
        assertFalse(highPlan.approved());
        assertTrue(highPlan.violations().contains("CPU_CORES_OUT_OF_RANGE"));
    }

    @Test
    void blocksUnsupportedResidencyAndDeprecatedModules() {
        var bad = new EnvironmentSpec("bad-env", Tier.DEV, "XX", 1, 4, false, List.of("legacy-ingress"), Map.of());
        var plan = guard.plan(bad, standardCatalog());

        assertFalse(plan.approved());
        assertTrue(plan.violations().contains("UNSUPPORTED_RESIDENCY_PACK:XX"));
        assertTrue(plan.violations().contains("DEPRECATED_MODULE:legacy-ingress"));
        assertEquals(Action.BLOCKED, plan.changes().get(0).action());
    }

    @Test
    void rejectsNullOrEmptySpecAndEmptyEvalSuite() {
        assertThrows(IllegalArgumentException.class, () -> guard.plan(null, standardCatalog()));
        assertThrows(IllegalArgumentException.class, () -> guard.plan(
            new EnvironmentSpec("  ", Tier.DEV, "SG", 1, 4, true, List.of("vpc-core"), Map.of()), standardCatalog()
        ));
        var emptyMods = new EnvironmentSpec("no-mods", Tier.DEV, "SG", 1, 4, true, List.of(), Map.of());
        var plan = guard.plan(emptyMods, standardCatalog());
        assertFalse(plan.approved());
        assertTrue(plan.violations().contains("EMPTY_MODULE_SET"));
        assertThrows(IllegalArgumentException.class, () -> guard.evaluateEvalSuite(List.of(), standardCatalog()));
    }

    @Test
    void failsLoudlyWhenModuleCatalogProbeThrowsOrReturnsNull() {
        var spec = new EnvironmentSpec("prod-x", Tier.PROD, "SG", 2, 8, true, List.of("vpc-core"), Map.of());
        assertThrows(IllegalStateException.class, () -> guard.plan(spec, id -> {
            throw new RuntimeException("registry timeout");
        }));
        assertThrows(IllegalStateException.class, () -> guard.plan(spec, id -> null));
    }

    @Test
    void maintainsDeterministicDigestAcrossRepeatedPlanning() {
        var spec = new EnvironmentSpec("idemp", Tier.STAGING, "NL", 2, 8, true, List.of("kms-vault", "vpc-core"), Map.of());
        var first = guard.plan(spec, standardCatalog());
        var second = guard.plan(spec, standardCatalog());

        assertEquals(first.configDigestSha256(), second.configDigestSha256());
        assertEquals(first.changes(), second.changes());
    }

    @Test
    void evaluatesFixedTwelveCasePlatformProvisioningSuiteFromBaselineToFullPass() {
        var summary = guard.evaluateEvalSuite(EnvironmentProvisioningGuard.DEFAULT_EVAL_CASES, standardCatalog());
        assertEquals(12, summary.total());
        assertEquals(2, summary.baselinePassed());
        assertEquals(12, summary.passed());
    }
}
