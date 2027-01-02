package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Question Q0505:
 * {@code net/minecraft/network/syncher/EntityDataSerializers#m_135050_} (registerSerializer).
 *
 * <p>Covers {@code patches/net/minecraft/network/syncher/EntityDataSerializers.java.patch#1.1}:
 * {@code if (SERIALIZERS.add(serializer) >= 256) throw new RuntimeException("Vanilla DataSerializer ID limit exceeded");}
 * exercising both IDs below 256 (including boundary 255) and ID 256 (throws RuntimeException).
 */
public final class Q0505Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0505";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1 (notTaken branch): registering a serializer under ID 256 succeeds and is retrievable.
        EntityDataSerializer<Integer> probe = createDummySerializer();
        EntityDataSerializers.registerSerializer(probe);
        int startId = EntityDataSerializers.getSerializedId(probe);

        JsonObject probeOut = new JsonObject();
        probeOut.addProperty("case", "under_limit_probe");
        probeOut.addProperty("registeredUnder256", startId >= 0 && startId < 256);
        probeOut.addProperty("lookupMatches", EntityDataSerializers.getSerializer(startId) == probe);
        ctx.recordReturn("EntityDataSerializers.registerSerializer", probeOut);

        // Fill remaining vanilla IDs up through 255 (still notTaken branch).
        boolean filledTo255Ok = true;
        EntityDataSerializer<Integer> lastUnderLimit = probe;
        for (int targetId = startId + 1; targetId <= 255; targetId++) {
            EntityDataSerializer<Integer> dummy = createDummySerializer();
            try {
                EntityDataSerializers.registerSerializer(dummy);
                lastUnderLimit = dummy;
            } catch (RuntimeException ex) {
                filledTo255Ok = false;
                break;
            }
        }
        int lastId = EntityDataSerializers.getSerializedId(lastUnderLimit);
        JsonObject boundaryOut = new JsonObject();
        boundaryOut.addProperty("case", "boundary_255");
        boundaryOut.addProperty("filledTo255Ok", filledTo255Ok);
        boundaryOut.addProperty("lastIdIs255", lastId == 255);
        ctx.recordReturn("EntityDataSerializers.registerSerializer", boundaryOut);

        // Case 2 (taken branch): ID 256 must throw RuntimeException("Vanilla DataSerializer ID limit exceeded").
        EntityDataSerializer<Integer> overflow = createDummySerializer();
        JsonObject overflowOut = new JsonObject();
        overflowOut.addProperty("case", "overflow_256");
        try {
            EntityDataSerializers.registerSerializer(overflow);
            overflowOut.addProperty("threw", false);
        } catch (RuntimeException ex) {
            overflowOut.addProperty("threw", true);
            overflowOut.addProperty("exceptionClass", ex.getClass().getName());
            if (ex.getMessage() != null) {
                overflowOut.addProperty("message", ex.getMessage());
            } else {
                overflowOut.add("message", JsonNull.INSTANCE);
            }
        }
        ctx.recordReturn("EntityDataSerializers.registerSerializer", overflowOut);
    }

    private static EntityDataSerializer<Integer> createDummySerializer() {
        return EntityDataSerializer.simple((buf, val) -> buf.writeVarInt(val), FriendlyByteBuf::readVarInt);
    }
}
