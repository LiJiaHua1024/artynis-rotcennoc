package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client;

import io.github.lijiahua1024.rotcennoc.testmods.reach.client.ParticleProbeState;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replicates fabric-registry-sync-v0's ParticleManagerMixin pattern: shadows the vanilla
 * Int2ObjectMap providers field and injects at the constructor RETURN. The probe provider
 * registration only works while the vanilla field type and constructor structure survive.
 */
@Mixin(ParticleEngine.class)
abstract class ParticleEngineProbeMixin {
    @Shadow
    @Final
    private Int2ObjectMap<ParticleProvider<?>> providers;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void artynis$probeRegister(ClientLevel level, TextureManager textureManager, CallbackInfo ci) {
        int cloudId = BuiltInRegistries.PARTICLE_TYPE.getId(ParticleTypes.CLOUD);
        providers.put(cloudId, new ParticleProvider<SimpleParticleType>() {
            @Override
            public Particle createParticle(SimpleParticleType options, ClientLevel world,
                                           double x, double y, double z, double dx, double dy, double dz) {
                ParticleProbeState.FACTORY_INVOKED.incrementAndGet();
                return null;
            }
        });
    }
}
