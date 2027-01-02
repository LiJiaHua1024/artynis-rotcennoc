package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0504: {@code net/minecraft/network/syncher/EntityDataSerializers#m_135048_} (getSerializer).
 *
 * <p>Covers {@code patches/net/minecraft/network/syncher/EntityDataSerializers.java.patch#1.2}:
 * delegating lookup to {@code ForgeHooks.getSerializer} so Forge-registered serializers resolve.
 */
public final class Q0504Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0504_custom_serializer");

    @Override
    public String questionId() {
        return "Q0504";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EntityDataSerializer<Integer> custom = getOrRegisterCustomSerializer();
        int customId = EntityDataSerializers.getSerializedId(custom);
        EntityDataSerializer<?> lookedUpCustom = EntityDataSerializers.getSerializer(customId);
        EntityDataSerializer<?> lookedUpByte = EntityDataSerializers.getSerializer(0);
        EntityDataSerializer<?> lookedUpMissing = EntityDataSerializers.getSerializer(9999);

        JsonObject out = new JsonObject();
        out.addProperty("customIdValid", customId >= 0);
        out.addProperty("customMatched", lookedUpCustom == custom);
        out.addProperty("vanillaByteMatched", lookedUpByte == EntityDataSerializers.BYTE);
        out.addProperty("missingIsNull", lookedUpMissing == null);
        ctx.recordReturn("EntityDataSerializers.getSerializer", out);
    }

    @SuppressWarnings("unchecked")
    private static EntityDataSerializer<Integer> getOrRegisterCustomSerializer() {
        ForgeRegistry<EntityDataSerializer<?>> reg =
                (ForgeRegistry<EntityDataSerializer<?>>) ForgeRegistries.ENTITY_DATA_SERIALIZERS.get();
        EntityDataSerializer<?> existing = reg.getValue(CUSTOM_ID);
        if (reg.containsKey(CUSTOM_ID) && existing != null) {
            return (EntityDataSerializer<Integer>) existing;
        }
        reg.unfreeze();
        try {
            EntityDataSerializer<Integer> serializer =
                    EntityDataSerializer.simple(FriendlyByteBuf::writeInt, FriendlyByteBuf::readInt);
            reg.register(CUSTOM_ID, serializer);
            return serializer;
        } finally {
            reg.freeze();
        }
    }
}
