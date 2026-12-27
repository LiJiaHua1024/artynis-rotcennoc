package io.github.lijiahua1024.rotcennoc.modloadingtest;

import net.minecraftforge.common.ForgeConfigSpec;

public final class ModLoadingTestConfig {
    public static final ForgeConfigSpec COMMON_SPEC;
    public static final ForgeConfigSpec.IntValue PROBE_MULTIPLIER;
    public static final ForgeConfigSpec.ConfigValue<String> PROBE_LABEL;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.push("probe");
        PROBE_MULTIPLIER = b.defineInRange("probeMultiplier", 42, 1, 1000);
        PROBE_LABEL = b.define("probeLabel", "artynis_cfg_default");
        b.pop();
        COMMON_SPEC = b.build();
    }

    private ModLoadingTestConfig() {}
}
