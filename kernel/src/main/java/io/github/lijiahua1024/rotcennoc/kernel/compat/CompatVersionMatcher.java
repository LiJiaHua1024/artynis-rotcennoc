package io.github.lijiahua1024.rotcennoc.kernel.compat;

import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;

/**
 * Matches installed Fabric or Forge mod versions against either Fabric SemVer predicates
 * ({@code ">=1.2.0 <2.0.0"}, {@code "^1.2.0"}, {@code "~1.2.0"}, {@code "*"}) or Maven version
 * ranges ({@code "[1.0,2.0)"}, {@code "[1.2.3]"}).
 */
public final class CompatVersionMatcher {
    public record MatchResult(boolean matched, boolean validSpec, String detail) {}

    private CompatVersionMatcher() {}

    public static MatchResult matches(String installedVersion, String rangeSpec) {
        if (rangeSpec == null || rangeSpec.isBlank()) {
            return new MatchResult(false, false, "empty version_range");
        }
        String spec = rangeSpec.trim();
        if (installedVersion == null || installedVersion.isBlank()) {
            return new MatchResult(false, true, "installed version is blank");
        }
        String installed = installedVersion.trim();
        if ("*".equals(spec)) {
            return new MatchResult(true, true, "wildcard match");
        }

        // 1. Maven range syntax: [a,b), (a,b], [1.2.3], etc. (reject malformed/unclosed brackets explicitly)
        if (spec.startsWith("[") || spec.startsWith("(") || spec.endsWith("]") || spec.endsWith(")")) {
            if (!((spec.startsWith("[") || spec.startsWith("("))
                    && (spec.endsWith("]") || spec.endsWith(")")))) {
                return new MatchResult(false, false, "unclosed Maven version_range '" + spec + "'");
            }
            try {
                VersionRange vr = VersionRange.createFromVersionSpec(spec);
                DefaultArtifactVersion dav = new DefaultArtifactVersion(installed);
                boolean ok = vr.containsVersion(dav);
                return new MatchResult(ok, true, ok ? "maven range matched" : "maven range mismatch");
            } catch (InvalidVersionSpecificationException e) {
                return new MatchResult(false, false, "invalid Maven version_range '" + spec + "': " + e.getMessage());
            }
        }

        // 2. Fabric Loader VersionPredicate syntax (>=1.0.0 <2.0.0, ^1.2.0, ~1.2.0, 1.2.x, ||)
        VersionPredicate predicate;
        try {
            predicate = VersionPredicate.parse(spec);
        } catch (VersionParsingException e) {
            return new MatchResult(false, false, "invalid SemVer version_range '" + spec + "': " + e.getMessage());
        }

        try {
            Version parsed = Version.parse(installed);
            boolean ok = predicate.test(parsed);
            return new MatchResult(ok, true, ok ? "semver predicate matched" : "semver predicate mismatch");
        } catch (VersionParsingException e) {
            // Fallback for non-strict Forge version strings when comparing simple operator clauses
            return matchSimpleArtifactClauses(installed, spec);
        }
    }

    private static MatchResult matchSimpleArtifactClauses(String installed, String spec) {
        DefaultArtifactVersion inst = new DefaultArtifactVersion(installed);
        String[] orBranches = spec.split("\\|\\|");
        for (String branch : orBranches) {
            String trimmed = branch.trim();
            if (trimmed.isEmpty()) continue;
            boolean branchOk = true;
            for (String clause : trimmed.split("\\s+")) {
                if (clause.isEmpty()) continue;
                int cmp;
                if (clause.startsWith(">=")) {
                    cmp = inst.compareTo(new DefaultArtifactVersion(clause.substring(2)));
                    if (cmp < 0) branchOk = false;
                } else if (clause.startsWith("<=")) {
                    cmp = inst.compareTo(new DefaultArtifactVersion(clause.substring(2)));
                    if (cmp > 0) branchOk = false;
                } else if (clause.startsWith(">")) {
                    cmp = inst.compareTo(new DefaultArtifactVersion(clause.substring(1)));
                    if (cmp <= 0) branchOk = false;
                } else if (clause.startsWith("<")) {
                    cmp = inst.compareTo(new DefaultArtifactVersion(clause.substring(1)));
                    if (cmp >= 0) branchOk = false;
                } else if (clause.startsWith("=")) {
                    cmp = inst.compareTo(new DefaultArtifactVersion(clause.substring(1)));
                    if (cmp != 0) branchOk = false;
                } else {
                    cmp = inst.compareTo(new DefaultArtifactVersion(clause));
                    if (cmp != 0) branchOk = false;
                }
            }
            if (branchOk) {
                return new MatchResult(true, true, "artifact version fallback matched");
            }
        }
        return new MatchResult(false, true, "artifact version fallback mismatch");
    }
}
