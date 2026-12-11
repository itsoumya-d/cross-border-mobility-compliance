package com.soumyadebnath.mobility.service;

import com.soumyadebnath.mobility.packs.CountryPackRegistry;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Automated cloud platform environment configuration validator, drift planner,
 * and reusable module provisioner backed by active residency packs.
 */
@Service
public class EnvironmentProvisioningGuard {

    public enum Tier { DEV, STAGING, PROD }

    public enum Action { NOOP, CREATE, UPDATE, BLOCKED }

    public record EnvironmentSpec(
        String envId,
        Tier tier,
        String residencyCountry,
        int replicaCount,
        int cpuCoresPerNode,
        boolean encryptionEnabled,
        List<String> moduleIds,
        Map<String, String> liveModuleVersions
    ) {}

    public record ModuleTemplate(String moduleId, String version, boolean deprecated, int minCpuCores) {}

    public record ResourceChange(String moduleId, Action action, String targetVersion, String reason) {}

    public record ProvisioningPlan(
        String envId,
        Tier tier,
        String residencyCountry,
        boolean approved,
        int packRuleCount,
        String configDigestSha256,
        List<ResourceChange> changes,
        List<String> violations
    ) {}

    public record ProvisioningEvalCase(
        String id,
        EnvironmentSpec spec,
        boolean expectedApproved,
        Action expectedFirstAction
    ) {}

    public record ProvisioningEvalSummary(int total, int baselinePassed, int passed, List<ProvisioningPlan> plans) {}

    public static final int MAX_CPU_CORES_PER_NODE = 64;

    public static final List<ProvisioningEvalCase> DEFAULT_EVAL_CASES = List.of(
        evalCase("e01-prod-sg-valid", Tier.PROD, "SG", 2, 8, true, List.of("vpc-core", "kms-vault"), Map.of("vpc-core", "1.4.0"), true, Action.NOOP),
        evalCase("e02-prod-sg-single-replica", Tier.PROD, "SG", 1, 8, true, List.of("vpc-core"), Map.of(), false, Action.BLOCKED),
        evalCase("e03-prod-unencrypted", Tier.PROD, "SG", 3, 8, false, List.of("vpc-core"), Map.of(), false, Action.BLOCKED),
        evalCase("e04-unsupported-residency", Tier.DEV, "ZZ", 1, 4, false, List.of("vpc-core"), Map.of(), false, Action.BLOCKED),
        evalCase("e05-prod-cpu-over-quota", Tier.PROD, "GB", 2, 128, true, List.of("vpc-core"), Map.of(), false, Action.BLOCKED),
        evalCase("e06-deprecated-module", Tier.STAGING, "SG", 2, 4, true, List.of("legacy-ingress"), Map.of(), false, Action.BLOCKED),
        evalCase("e07-dev-create-fresh", Tier.DEV, "NL", 1, 4, false, List.of("vpc-core"), Map.of(), true, Action.CREATE),
        evalCase("e08-staging-upgrade-drift", Tier.STAGING, "US", 2, 4, true, List.of("vpc-core"), Map.of("vpc-core", "1.3.0"), true, Action.UPDATE),
        evalCase("e09-cpu-below-module-min", Tier.DEV, "NZ", 1, 1, false, List.of("kms-vault"), Map.of(), false, Action.BLOCKED),
        evalCase("e10-prod-exact-boundary-64cpu", Tier.PROD, "CA", 2, 64, true, List.of("kms-vault"), Map.of("kms-vault", "2.1.0"), true, Action.NOOP),
        evalCase("e11-empty-modules-rejected", Tier.DEV, "SG", 1, 4, true, List.of(), Map.of(), false, Action.BLOCKED),
        evalCase("e12-prod-create-multi-module", Tier.PROD, "SG", 3, 16, true, List.of("vpc-core", "kms-vault"), Map.of(), true, Action.CREATE)
    );

    private static ProvisioningEvalCase evalCase(
        String id, Tier tier, String country, int replicas, int cpu, boolean encrypted,
        List<String> modules, Map<String, String> live, boolean expApproved, Action expAction
    ) {
        return new ProvisioningEvalCase(
            id,
            new EnvironmentSpec(id, tier, country, replicas, cpu, encrypted, modules, live),
            expApproved,
            expAction
        );
    }

    private final CountryPackRegistry packRegistry;

    public EnvironmentProvisioningGuard(CountryPackRegistry packRegistry) {
        if (packRegistry == null) {
            throw new IllegalArgumentException("packRegistry must not be null");
        }
        this.packRegistry = packRegistry;
    }

    public ProvisioningPlan plan(EnvironmentSpec spec, Function<String, ModuleTemplate> moduleCatalog) {
        if (spec == null || spec.envId() == null || spec.envId().isBlank()) {
            throw new IllegalArgumentException("spec and envId must be non-blank");
        }
        if (spec.tier() == null) {
            throw new IllegalArgumentException("spec.tier must not be null");
        }
        if (moduleCatalog == null) {
            throw new IllegalArgumentException("moduleCatalog must not be null");
        }

        List<String> violations = new ArrayList<>();
        String country = spec.residencyCountry() == null ? "" : spec.residencyCountry().trim().toUpperCase(Locale.ROOT);
        int ruleCount = 0;
        if (!packRegistry.isSupported(country)) {
            violations.add("UNSUPPORTED_RESIDENCY_PACK:" + country);
        } else {
            ruleCount = packRegistry.getRules(country).size();
        }
        if (spec.replicaCount() < 1) {
            violations.add("REPLICA_COUNT_INVALID");
        }
        if (spec.tier() == Tier.PROD && spec.replicaCount() < 2) {
            violations.add("PROD_REQUIRES_MULTI_REPLICA");
        }
        if (spec.tier() == Tier.PROD && !spec.encryptionEnabled()) {
            violations.add("PROD_REQUIRES_ENCRYPTION");
        }
        if (spec.cpuCoresPerNode() < 1 || spec.cpuCoresPerNode() > MAX_CPU_CORES_PER_NODE) {
            violations.add("CPU_CORES_OUT_OF_RANGE");
        }
        List<String> modules = spec.moduleIds() == null ? List.of() : spec.moduleIds();
        if (modules.isEmpty()) {
            violations.add("EMPTY_MODULE_SET");
        }

        Map<String, String> live = spec.liveModuleVersions() == null ? Map.of() : spec.liveModuleVersions();
        Map<String, ModuleTemplate> resolved = new LinkedHashMap<>();
        for (String modId : modules) {
            if (modId == null || modId.isBlank()) {
                violations.add("BLANK_MODULE_ID");
                continue;
            }
            final ModuleTemplate tpl;
            try {
                tpl = moduleCatalog.apply(modId);
            } catch (RuntimeException ex) {
                throw new IllegalStateException("Module catalog lookup failed for " + modId + ": " + ex.getMessage(), ex);
            }
            if (tpl == null) {
                throw new IllegalStateException("Module catalog lookup returned null for " + modId);
            }
            if (tpl.deprecated()) {
                violations.add("DEPRECATED_MODULE:" + modId);
            }
            if (spec.cpuCoresPerNode() < tpl.minCpuCores()) {
                violations.add("INSUFFICIENT_CPU_FOR_MODULE:" + modId);
            }
            resolved.put(modId, tpl);
        }

        boolean approved = violations.isEmpty();
        List<ResourceChange> changes = new ArrayList<>();
        if (!approved) {
            changes.add(new ResourceChange(modules.isEmpty() ? "_env" : modules.get(0), Action.BLOCKED, "none", String.join(",", violations)));
        } else {
            for (var entry : resolved.entrySet()) {
                String id = entry.getKey();
                String targetVer = entry.getValue().version();
                String currentVer = live.get(id);
                Action act = currentVer == null ? Action.CREATE : (currentVer.equals(targetVer) ? Action.NOOP : Action.UPDATE);
                changes.add(new ResourceChange(id, act, targetVer, act == Action.NOOP ? "in-sync" : "drift-reconcile"));
            }
        }
        String digest = computeDigest(spec, country, ruleCount, resolved);
        return new ProvisioningPlan(
            spec.envId(), spec.tier(), country, approved, ruleCount, digest,
            Collections.unmodifiableList(changes), Collections.unmodifiableList(violations)
        );
    }

    public ProvisioningEvalSummary evaluateEvalSuite(List<ProvisioningEvalCase> cases, Function<String, ModuleTemplate> catalog) {
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("cases must be non-empty");
        }
        int baselinePassed = 0;
        int passed = 0;
        List<ProvisioningPlan> plans = new ArrayList<>(cases.size());
        for (ProvisioningEvalCase c : cases) {
            if (c.expectedApproved() && c.expectedFirstAction() == Action.CREATE) {
                baselinePassed++;
            }
            ProvisioningPlan p = plan(c.spec(), catalog);
            plans.add(p);
            Action first = p.changes().isEmpty() ? Action.BLOCKED : p.changes().get(0).action();
            if (p.approved() == c.expectedApproved() && first == c.expectedFirstAction()) {
                passed++;
            }
        }
        return new ProvisioningEvalSummary(cases.size(), baselinePassed, passed, Collections.unmodifiableList(plans));
    }

    private String computeDigest(EnvironmentSpec spec, String country, int ruleCount, Map<String, ModuleTemplate> resolved) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            TreeMap<String, String> sortedMods = new TreeMap<>();
            resolved.forEach((k, v) -> sortedMods.put(k, v.version()));
            String payload = String.join("|", spec.envId(), spec.tier().name(), country,
                Integer.toString(ruleCount), Integer.toString(spec.replicaCount()),
                Integer.toString(spec.cpuCoresPerNode()), Boolean.toString(spec.encryptionEnabled()), sortedMods.toString());
            return HexFormat.of().formatHex(md.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to hash provisioning plan", ex);
        }
    }
}
