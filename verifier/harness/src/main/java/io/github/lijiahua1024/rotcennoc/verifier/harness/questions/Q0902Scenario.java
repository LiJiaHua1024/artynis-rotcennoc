package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.common.collect.ImmutableSet;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0902: {@code net/minecraft/world/entity/npc/Villager#m_5677_} (getTypeName).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/npc/Villager.java.patch#2.1}:
 * prefixing non-minecraft villager profession translation keys with the profession namespace.
 */
public final class Q0902Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_PROF_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0902_prof");

    @Override
    public String questionId() {
        return "Q0902";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        VillagerProfession customProf = getOrRegisterProfession();
        var villager = new Villager(EntityType.VILLAGER, level) {
            @Override
            public Component getTypeName() {
                return super.getTypeName();
            }
        };
        villager.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        try {
            villager.setVillagerData(villager.getVillagerData().setProfession(customProf));
            record(ctx, "custom_prof", villager.getTypeName());

            villager.setVillagerData(villager.getVillagerData().setProfession(VillagerProfession.FARMER));
            record(ctx, "vanilla_farmer", villager.getTypeName());
        } finally {
            villager.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, Component typeName) {
        String key = typeName.getContents() instanceof TranslatableContents tc ? tc.getKey() : typeName.getString();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("translationKey", key);
        ctx.recordReturn("Villager.getTypeName", out);
    }

    @SuppressWarnings("unchecked")
    private static VillagerProfession getOrRegisterProfession() {
        VillagerProfession existing = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(CUSTOM_PROF_ID);
        if (ForgeRegistries.VILLAGER_PROFESSIONS.containsKey(CUSTOM_PROF_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<VillagerProfession> reg = (ForgeRegistry<VillagerProfession>) ForgeRegistries.VILLAGER_PROFESSIONS;
        MappedRegistry<VillagerProfession> builtin =
                (MappedRegistry<VillagerProfession>) (Object) BuiltInRegistries.VILLAGER_PROFESSION;
        builtin.unfreeze();
        reg.unfreeze();
        try {
            VillagerProfession prof = new VillagerProfession(
                    CUSTOM_PROF_ID.toString(),
                    holder -> false,
                    holder -> false,
                    ImmutableSet.of(),
                    ImmutableSet.of(),
                    null);
            Registry.register(builtin, CUSTOM_PROF_ID, prof);
            return prof;
        } finally {
            reg.freeze();
            builtin.freeze();
        }
    }
}
