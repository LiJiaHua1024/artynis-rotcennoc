package dev.artynis.pilot.insert;

import dev.artynis.pilot.probe.PilotModeConfig;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

public class PilotInsertMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() { return null; }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!PilotModeConfig.isInsert()) return false;
        if (mixinClassName.endsWith("BlockPopExperienceInvoker")) return PilotModeConfig.isSampleEnabled("S2");
        if (mixinClassName.endsWith("S1LivingEntityInsertMixin")) return PilotModeConfig.isSampleEnabled("S1");
        if (mixinClassName.endsWith("S2ServerPlayerGameModeInsertMixin")) return PilotModeConfig.isSampleEnabled("S2");
        if (mixinClassName.endsWith("S3ItemStackInsertMixin")) return PilotModeConfig.isSampleEnabled("S3");
        if (mixinClassName.endsWith("S4ExplosionInsertMixin")) return PilotModeConfig.isSampleEnabled("S4");
        if (mixinClassName.endsWith("S5ChatScreenInsertMixin")) return PilotModeConfig.isSampleEnabled("S5");
        return false;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() { return null; }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
