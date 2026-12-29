package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/** LivingEntity#getBedOrientation (m_21259_) over random bed / non-bed blocks and sleeping states. */
final class LivingBedOrientationCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LivingBedOrientationCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        BlockPos pos = CaseRecorder.pos(c.get("pos"));
        String kind = c.get("kind").getAsString();
        Direction facing = EntityCaseSupport.facing(c.get("facing").getAsString());
        EntityCaseSupport.placeKind(level, pos, kind, facing);
        LivingEntity living = (LivingEntity) EntityCaseSupport.create(level, c.get("entity").getAsString());
        living.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        if (living instanceof Mob mob) {
            mob.setNoAi(true);
        }
        living.setNoGravity(true);
        level.addFreshEntity(living);
        if (!"none".equals(kind)) {
            living.startSleeping(pos);
        }

        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(
                () -> out.addProperty("dir", EntityCaseSupport.dirName(living.getBedOrientation()))));
        out.addProperty("occupied", EntityCaseSupport.occupied(level.getBlockState(pos)));
        out.addProperty("sleepingPos", living.getSleepingPos().isPresent());
        if (living.isSleeping()) {
            living.stopSleeping();
        }
        out.addProperty("occupiedAfterStop", EntityCaseSupport.occupied(level.getBlockState(pos)));
        rec.result("LivingEntity.getBedOrientation", out);

        if (!living.isRemoved()) {
            living.discard();
        }
        EntityCaseSupport.clearKind(level, pos, kind, facing);
    }
}
