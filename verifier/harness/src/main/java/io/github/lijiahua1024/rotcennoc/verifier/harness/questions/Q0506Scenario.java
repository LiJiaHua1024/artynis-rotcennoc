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
 * Q0506: {@code net/minecraft/network/syncher/EntityDataSerializers#m_135052_} (getSerializedId).
 *
 * <p>Covers {@code patches/net/minecraft/network/syncher/EntityDataSerializers.java.patch#1.3}:
 * delegating to {@code ForgeHooks.getSerializerId(serializer, SERIALIZERS)} so Forge-registered
 * serializers resolve to their registry ID instead of {@code -1}.
 */
public final class Q0506Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0506_custom_serializer");

    @Override
    public String questionId() {
        return "Q0506";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EntityDataSerializer<?> custom = getOrRegisterCustomSerializer();
        int customId = EntityDataSerializers.getSerializedId(custom);
        int vanillaId = EntityDataSerializers.getSerializedId(EntityDataSerializers.INT);
        JsonObject out = new JsonObject();
        out.addProperty("customFound", customId >= 0);
        out.addProperty("customIdAtLeast256", customId >= 256);
        out.addProperty("vanillaFound", vanillaId >= 0);
        ctx.recordReturn("EntityDataSerializers.getSerializedId", out);
    }

    @SuppressWarnings("unchecked")
    private static EntityDataSerializer<?> getOrRegisterCustomSerializer() {
        ForgeRegistry<EntityDataSerializer<?>> reg =
                (ForgeRegistry<EntityDataSerializer<?>>) ForgeRegistries.ENTITY_DATA_SERIALIZERS.get();
        if (reg == null) {
            throw new IllegalStateException("ENTITY_DATA_SERIALIZERS registry not available");
        }
        EntityDataSerializer<?> existing = reg.getValue(CUSTOM_SER_ID);
        if (reg.containsKey(CUSTOM_SER_ID) && existing != null) {
            return existing;
        }
        reg.unfreeze();
        try {
            EntityDataSerializer<Long> ser =
                    EntityDataSerializer.simple(FriendlyByteBuf::writeLong, FriendlyByteBuf::readLong);
            reg.register(CUSTOM_SER_ID, ser);
            return ser;
        } finally {
            reg.freeze();
        }
    }
}
