package io.github.lijiahua1024.rotcennoc.kernel;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Zero-mixin IMixinConfigPlugin used strictly to run ArtynisPatchInstaller during
 * MixinProcessor.selectConfigs() BEFORE MixinProcessor.prepareConfigs() builds ClassInfo
 * metadata for target classes. Does not use preApply/postApply (D8).
 */
public final class ArtynisEarlyPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        ArtynisPatchInstaller.installOnce("IMixinConfigPlugin.onLoad");
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
