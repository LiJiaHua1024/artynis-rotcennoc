package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.Pig;

/**
 * Q0507: {@code net/minecraft/network/syncher/SynchedEntityData#m_135353_} (defineId).
 *
 * <p>Covers both changes in {@code patches/net/minecraft/network/syncher/SynchedEntityData.java.patch#1}:
 * <ul>
 *   <li>#1.1: runs the owner-class check unconditionally (even when debug logging is off)</li>
 *   <li>#1.2: logs mismatch at WARN instead of DEBUG</li>
 * </ul>
 * Calling {@code defineId} for {@link Pig} from this scenario class triggers the mismatch WARN log
 * captured by {@code TraceLogAppender}.
 */
public final class Q0507Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0507";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EntityDataAccessor<Boolean> accessor = SynchedEntityData.defineId(Pig.class, EntityDataSerializers.BOOLEAN);
        JsonObject out = new JsonObject();
        out.addProperty("accessorCreated", accessor != null);
        out.addProperty("serializerMatches", accessor.getSerializer() == EntityDataSerializers.BOOLEAN);
        ctx.recordReturn("SynchedEntityData.defineId", out);
    }
}
