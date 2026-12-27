package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisClientForgeBootstrap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfig;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hand-written conflict patch (net.minecraft.client.Minecraft#<init>, D16 entrypoint method):
 * Preserves Fabric Loader's Hooks.startClient() early in <init>, then injects Forge's
 * ClientModLoader.begin(), RenderLevelStageEvent.RegisterStageEvent, onRegisterParticleProviders,
 * initClientHooks, and ClientModLoader.completeModLoading() at their exact Forge call sites.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Shadow @Final private PackRepository resourcePackRepository;
    @Shadow @Final private ReloadableResourceManager resourceManager;
    @Shadow @Final public ParticleEngine particleEngine;

    @Inject(
            method = "<init>",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/Minecraft;resourceManager:Lnet/minecraft/server/packs/resources/ReloadableResourceManager;",
                    opcode = Opcodes.PUTFIELD,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$beginClientModLoading(GameConfig gameConfig, CallbackInfo ci) {
        ArtynisClientForgeBootstrap.beginClientModLoading(
                (Minecraft) (Object) this, this.resourcePackRepository, this.resourceManager
        );
    }

    @Inject(
            method = "<init>",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/Minecraft;levelRenderer:Lnet/minecraft/client/renderer/LevelRenderer;",
                    opcode = Opcodes.PUTFIELD,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$postRegisterRenderLevelStageEvent(GameConfig gameConfig, CallbackInfo ci) {
        ArtynisClientForgeBootstrap.postRegisterRenderLevelStageEvent();
    }

    @Inject(
            method = "<init>",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/Minecraft;particleEngine:Lnet/minecraft/client/particle/ParticleEngine;",
                    opcode = Opcodes.PUTFIELD,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$onRegisterParticleProviders(GameConfig gameConfig, CallbackInfo ci) {
        ArtynisClientForgeBootstrap.onRegisterParticleProviders(this.particleEngine);
    }

    @Inject(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/platform/Window;updateVsync(Z)V",
                    shift = At.Shift.BEFORE
            )
    )
    private void artynis$initClientHooks(GameConfig gameConfig, CallbackInfo ci) {
        ArtynisClientForgeBootstrap.initClientHooks((Minecraft) (Object) this, this.resourceManager);
    }

    @Inject(method = "onGameLoadFinished", at = @At("TAIL"))
    private void artynis$completeClientModLoading(CallbackInfo ci) {
        ArtynisClientForgeBootstrap.completeClientModLoading(
                (Minecraft) (Object) this, BuiltInRegistriesAccessor::artynis$freeze
        );
    }
}
