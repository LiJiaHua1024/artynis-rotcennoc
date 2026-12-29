package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/** LivingEntity#startSleeping (m_5802_) over random bed / custom bed / non-bed blocks. */
final class LivingStartSleepingCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LivingStartSleepingCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void open() {
        TestHooks.setSink((name, fields) -> rec.event(name, NbtJson.fromMap(fields)));
    }

    @Override
    public void close() {
        TestHooks.reset();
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

        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            living.startSleeping(pos);
            out.addProperty("state", level.getBlockState(pos).toString());
            out.addProperty("occupied", EntityCaseSupport.occupied(level.getBlockState(pos)));
            out.addProperty("sleepingPos", living.getSleepingPos().isPresent());
            out.addProperty("pose", living.getPose().name());
        }));
        if (living.isSleeping()) {
            living.stopSleeping();
        }
        out.addProperty("stateAfterStop", level.getBlockState(pos).toString());
        out.addProperty("occupiedAfterStop", EntityCaseSupport.occupied(level.getBlockState(pos)));
        out.addProperty("sleepingAfterStop", living.isSleeping());
        rec.result("LivingEntity.startSleeping", out);

        if (!living.isRemoved()) {
            living.discard();
        }
        EntityCaseSupport.clearKind(level, pos, kind, facing);
    }
}
