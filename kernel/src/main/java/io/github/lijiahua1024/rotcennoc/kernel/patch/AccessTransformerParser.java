package io.github.lijiahua1024.rotcennoc.kernel.patch;

import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.objectweb.asm.commons.Remapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses Forge Access Transformer (.cfg) files declared by external Forge mods and maps
 * SRG class/field/method targets (including * and *() wildcards) into Intermediary entries.
 */
public final class AccessTransformerParser {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-at-parser");

    private AccessTransformerParser() {}

    public static List<PatchManifest.AccessTransformerEntry> parse(
            String content,
            String sourceLabel,
            SrgToIntermediaryMapper mapper,
            Remapper remapper
    ) {
        List<PatchManifest.AccessTransformerEntry> entries = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return entries;
        }
        String[] lines = content.split("\\R");
        for (int lineNo = 0; lineNo < lines.length; lineNo++) {
            String rawLine = lines[lineNo];
            int hash = rawLine.indexOf('#');
            String clean = (hash >= 0 ? rawLine.substring(0, hash) : rawLine).trim();
            if (clean.isEmpty()) continue;

            String[] parts = clean.split("\\s+");
            if (parts.length < 2) {
                LOGGER.warn("Ignoring malformed AT line {}:{} -> '{}'", sourceLabel, lineNo + 1, clean);
                continue;
            }
            String modifier = parts[0].trim();
            if (!isValidModifier(modifier)) {
                LOGGER.warn("Ignoring AT line {}:{} with invalid modifier '{}': '{}'",
                        sourceLabel, lineNo + 1, modifier, clean);
                continue;
            }
            String mojClass = parts[1].trim().replace('.', '/');
            String interClass = mapper.mapClass(mojClass);

            if (parts.length == 2) {
                entries.add(new PatchManifest.AccessTransformerEntry(
                        clean, modifier, mojClass, interClass, "class", null, null, null, "apply"
                ));
                continue;
            }

            String memberToken = parts[2].trim();
            if ("*".equals(memberToken)) {
                entries.add(new PatchManifest.AccessTransformerEntry(
                        clean, modifier, mojClass, interClass, "field", "*", "*", null, "apply"
                ));
            } else if ("*()".equals(memberToken)) {
                entries.add(new PatchManifest.AccessTransformerEntry(
                        clean, modifier, mojClass, interClass, "method", "*", "*", "*", "apply"
                ));
            } else {
                int paren = memberToken.indexOf('(');
                if (paren >= 0) {
                    String srgName = memberToken.substring(0, paren);
                    String mojDesc = memberToken.substring(paren);
                    String interName = mapper.mapMethodNameWithFallback(mojClass, srgName, mojDesc);
                    String interDesc = remapper.mapMethodDesc(mojDesc);
                    entries.add(new PatchManifest.AccessTransformerEntry(
                            clean, modifier, mojClass, interClass, "method", srgName, interName, interDesc, "apply"
                    ));
                } else {
                    String interName = mapper.mapFieldNameWithFallback(mojClass, memberToken);
                    entries.add(new PatchManifest.AccessTransformerEntry(
                            clean, modifier, mojClass, interClass, "field", memberToken, interName, null, "apply"
                    ));
                }
            }
        }
        return entries;
    }

    public static Map<String, List<PatchManifest.AccessTransformerEntry>> groupByInterClass(
            List<PatchManifest.AccessTransformerEntry> entries
    ) {
        Map<String, List<PatchManifest.AccessTransformerEntry>> map = new LinkedHashMap<>();
        for (PatchManifest.AccessTransformerEntry entry : entries) {
            map.computeIfAbsent(entry.interClass(), k -> new ArrayList<>()).add(entry);
        }
        return map;
    }

    private static boolean isValidModifier(String mod) {
        String base = mod;
        if (base.endsWith("+f") || base.endsWith("-f")) {
            base = base.substring(0, base.length() - 2);
        }
        return "public".equals(base) || "protected".equals(base) || "default".equals(base) || "private".equals(base);
    }
}
