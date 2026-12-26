package dev.artynis.pilot.insert.mixin;

import dev.artynis.pilot.insert.PilotExplosionAccess;
import dev.artynis.pilot.probe.PilotProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(Explosion.class)
public abstract class S4ExplosionInsertMixin implements PilotExplosionAccess {
    @Shadow @Final private Level level;
    @Shadow @Final private double x;
    @Shadow @Final private double y;
    @Shadow @Final private double z;
    @Shadow @Final private float radius;

    @Unique private Vec3 pilot$position;
    @Unique private BlockPos pilot$curPos;

    @Inject(
            method = "<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Explosion$BlockInteraction;)V",
            at = @At("TAIL")
    )
    private void pilot$initPosition(Level level, Entity entity, DamageSource ds, ExplosionDamageCalculator calc,
                                    double x, double y, double z, float r, boolean fire, Explosion.BlockInteraction mode,
                                    CallbackInfo ci) {
        this.pilot$position = new Vec3(this.x, this.y, this.z);
    }

    @Override
    public Vec3 pilotGetPosition() {
        return this.pilot$position;
    }

    @ModifyVariable(
            method = "explode",
            at = @At(
                    value = "INVOKE_ASSIGN",
                    target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;",
                    shift = At.Shift.AFTER
            )
    )
    private List<Entity> pilot$onExplosionDetonate(List<Entity> entities) {
        ForgeEventFactory.onExplosionDetonate(this.level, (Explosion) (Object) this, entities, this.radius * 2.0F);
        return entities;
    }

    @Redirect(
            method = "finalizeExplosion",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;",
                    ordinal = 0
            )
    )
    private BlockState pilot$captureBlockPos(Level level, BlockPos pos) {
        this.pilot$curPos = pos;
        return level.getBlockState(pos);
    }

    @Redirect(
            method = "finalizeExplosion",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/Block;dropFromExplosion(Lnet/minecraft/world/level/Explosion;)Z"
            )
    )
    private boolean pilot$canDropFromExplosion(Block block, Explosion explosion) {
        if (PilotProbeState.s4WatchExplosion == explosion
                && (PilotProbeState.s4WatchBlockPos == null || PilotProbeState.s4WatchBlockPos.equals(this.pilot$curPos))) {
            PilotProbeState.s4CanDropCount++;
        }
        return block.dropFromExplosion(explosion);
    }

    @Redirect(
            method = "finalizeExplosion",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z",
                    ordinal = 0
            )
    )
    private boolean pilot$deferSetAirToExplodedCallback(Level level, BlockPos pos, BlockState state, int flags) {
        return true;
    }

    @Redirect(
            method = "finalizeExplosion",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/Block;wasExploded(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Explosion;)V"
            )
    )
    private void pilot$onBlockExploded(Block block, Level level, BlockPos pos, Explosion explosion) {
        if (PilotProbeState.s4WatchExplosion == explosion
                && (PilotProbeState.s4WatchBlockPos == null || PilotProbeState.s4WatchBlockPos.equals(pos))) {
            PilotProbeState.s4OnBlockExplodedCount++;
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        block.wasExploded(level, pos, explosion);
    }
}
