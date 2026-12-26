package dev.artynis.pilot.probe;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Controls pilot mode (baseline | replace | insert), replace hook point, and active samples. */
public final class PilotModeConfig {
    private PilotModeConfig() {}

    public static String mode() {
        return System.getProperty("pilot.mode", "baseline").trim().toLowerCase();
    }

    /** game_transformer (before Mixin) or pre_apply (IMixinConfigPlugin.preApply) */
    public static String replaceHook() {
        return System.getProperty("pilot.replace.hook", "game_transformer").trim().toLowerCase();
    }

    public static Set<String> enabledSamples() {
        String raw = System.getProperty("pilot.samples", "S1,S2,S3,S4,S5").trim();
        if (raw.isEmpty()) return Collections.emptySet();
        Set<String> set = new HashSet<>();
        for (String s : raw.split(",")) {
            String t = s.trim().toUpperCase();
            if (!t.isEmpty()) set.add(t);
        }
        return set;
    }

    public static boolean isSampleEnabled(String sample) {
        return enabledSamples().contains(sample.toUpperCase());
    }

    public static boolean isReplace() {
        return "replace".equals(mode());
    }

    public static boolean isInsert() {
        return "insert".equals(mode());
    }

    public static boolean isBaseline() {
        return "baseline".equals(mode());
    }

    public static boolean useGameTransformerHook() {
        return isReplace() && "game_transformer".equals(replaceHook());
    }

    public static boolean usePreApplyHook() {
        return isReplace() && "pre_apply".equals(replaceHook());
    }

    public static String forgeClientJarPath() {
        return System.getProperty("pilot.forge.jar",
                "e:\\artynis-rotcennoc\\pilot\\.cache\\forge-client\\libraries\\net\\minecraftforge\\forge\\1.20.1-47.4.32\\forge-1.20.1-47.4.32-client.jar");
    }

    public static String vanillaSrgJarPath() {
        return System.getProperty("pilot.vanilla.srg.jar",
                "e:\\artynis-rotcennoc\\pilot\\.cache\\forge-client\\libraries\\net\\minecraft\\client\\1.20.1-20230612.114412\\client-1.20.1-20230612.114412-srg.jar");
    }

    public static String mojangMappingsPath() {
        return System.getProperty("pilot.mojang.mappings",
                "e:\\artynis-rotcennoc\\pilot\\.cache\\forge-client\\libraries\\net\\minecraft\\client\\1.20.1-20230612.114412\\client-1.20.1-20230612.114412-mappings.txt");
    }

    public static String mcpConfigZipPath() {
        return System.getProperty("pilot.mcp.zip",
                "e:\\artynis-rotcennoc\\pilot\\.cache\\downloads\\mcp_config-1.20.1-20230612.114412.zip");
    }

    public static String intermediaryJarPath() {
        return System.getProperty("pilot.intermediary.jar",
                "e:\\artynis-rotcennoc\\pilot\\.cache\\downloads\\intermediary-1.20.1-v2.jar");
    }
}
