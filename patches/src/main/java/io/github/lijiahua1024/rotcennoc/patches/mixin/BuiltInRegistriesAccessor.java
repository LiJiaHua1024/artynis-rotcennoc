package io.github.lijiahua1024.rotcennoc.patches.mixin;

import net.minecraft.core.registries.BuiltInRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(BuiltInRegistries.class)
public interface BuiltInRegistriesAccessor {
    @Invoker("freeze")
    static void artynis$freeze() {
        throw new AssertionError();
    }
}
