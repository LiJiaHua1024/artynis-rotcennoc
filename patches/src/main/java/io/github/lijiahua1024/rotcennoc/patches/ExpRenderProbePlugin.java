package io.github.lijiahua1024.rotcennoc.patches;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Gates Task 14 experimental render-probe mixins behind explicit JVM flags so default runs and
 * CI Fast Check remain unaffected.
 */
public final class ExpRenderProbePlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".ExpSimpleBakedModelMixin")
                || mixinClassName.endsWith(".ExpClientLevelModelDataMixin")
                || mixinClassName.endsWith(".ExpItemBlockRenderTypesMixin")) {
            return Boolean.getBoolean("artynis.exp.frapiBridge");
        }
        if (mixinClassName.endsWith(".ExpItemRendererMixin")) {
            return Boolean.getBoolean("artynis.exp.forgeRenderHooks");
        }
        if (mixinClassName.endsWith(".ExpLevelRendererStageMixin")) {
            return Boolean.getBoolean("artynis.exp.forgeRenderHooks")
                    && FabricLoader.getInstance().isModLoaded("sodium");
        }
        return true;
    }

    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
