package dev.artynis.pilot.replace;

import dev.artynis.pilot.probe.PilotModeConfig;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Candidate Replace Hook #1: Applies Forge replacements inside IMixinConfigPlugin.preApply.
 * Only active when -Dpilot.mode=replace -Dpilot.replace.hook=pre_apply.
 */
public class PilotReplaceMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() { return null; }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!PilotModeConfig.usePreApplyHook()) return false;
        if (mixinClassName.endsWith("S1LivingEntityReplaceAnchorMixin")) return PilotModeConfig.isSampleEnabled("S1");
        if (mixinClassName.endsWith("S2ServerPlayerGameModeReplaceAnchorMixin")) return PilotModeConfig.isSampleEnabled("S2");
        if (mixinClassName.endsWith("S3ItemStackReplaceAnchorMixin")) return PilotModeConfig.isSampleEnabled("S3");
        if (mixinClassName.endsWith("S3HolderReplaceAnchorMixin")) return PilotModeConfig.isSampleEnabled("S3");
        if (mixinClassName.endsWith("S4ExplosionReplaceAnchorMixin")) return PilotModeConfig.isSampleEnabled("S4");
        if (mixinClassName.endsWith("S5ChatScreenReplaceAnchorMixin")) return PilotModeConfig.isSampleEnabled("S5");
        return false;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() { return null; }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (PilotModeConfig.usePreApplyHook()) {
            ForgePatchEngine.get().transformClassNode(targetClass);
        }
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
