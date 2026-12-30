package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Minecraft.class)
public interface MinecraftInvoker {
    @Invoker("startUseItem")
    void artynis$invokeStartUseItem();
}
