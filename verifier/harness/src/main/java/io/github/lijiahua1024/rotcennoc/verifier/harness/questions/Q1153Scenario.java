package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.entity.PartEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1153: {@code net/minecraft/world/level/Level#getEntities(EntityTypeTest, AABB, Predicate, List, int)}.
 *
 * <p>Covers both Forge edits in {@code Level.java.patch}:
 * <ul>
 *   <li>#13.1: disabling the vanilla {@code EnderDragon} part loop with {@code if (false)}</li>
 *   <li>#14.1: iterating {@code this.getPartEntities()} with type, AABB, predicate, and limit checks</li>
 * </ul>
 */
public final class Q1153Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1153";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        double x = QuestionArena.ORIGIN.getX() + 0.5;
        double y = QuestionArena.ORIGIN.getY();
        double z = QuestionArena.ORIGIN.getZ() + 0.5;

        EnderDragon dragon = EntityType.ENDER_DRAGON.create(level);
        if (dragon == null) {
            throw new IllegalStateException("Failed to create ender dragon for Q1153");
        }
        dragon.setNoAi(true);
        dragon.setPos(x, y, z);

        final PartEntity<?>[] partsHolder = new PartEntity<?>[1];
        Zombie host = new Zombie(EntityType.ZOMBIE, level) {
            @Override
            public boolean isMultipartEntity() {
                return true;
            }

            @Override
            public PartEntity<?>[] getParts() {
                return partsHolder;
            }
        };
        host.setNoAi(true);
        host.setPos(x, y, z);
        PartEntity<Zombie> customPart = new PartEntity<>(host) {
            @Override
            protected void defineSynchedData() {
            }

            @Override
            protected void readAdditionalSaveData(CompoundTag tag) {
            }

            @Override
            protected void addAdditionalSaveData(CompoundTag tag) {
            }
        };
        customPart.setPos(x, y, z);
        partsHolder[0] = customPart;

        try {
            level.addFreshEntity(dragon);
            level.addFreshEntity(host);
            AABB searchBox = new AABB(x - 16.0, y - 16.0, z - 16.0, x + 16.0, y + 16.0, z + 16.0);
            AABB farBox = new AABB(x + 200.0, y, z + 200.0, x + 210.0, y + 10.0, z + 210.0);

            // Case 1: dragon parts appear exactly once on Forge (#13.1 prevents duplicate, #14.1 adds them).
            List<Entity> dragonParts = new ArrayList<>();
            level.getEntities(EntityTypeTest.forClass(Entity.class), searchBox,
                    e -> e instanceof EnderDragonPart, dragonParts, 100);
            JsonObject dOut = new JsonObject();
            dOut.addProperty("case", "dragon_parts_no_dup");
            dOut.addProperty("count", dragonParts.size());
            dOut.addProperty("expectedParts", dragon.getSubEntities().length);
            ctx.recordReturn("Level.getEntities", dOut);

            // Case 2: custom PartEntity found via getPartEntities() (#14.1).
            List<Entity> customFound = new ArrayList<>();
            level.getEntities(EntityTypeTest.forClass(Entity.class), searchBox,
                    e -> e == customPart, customFound, 10);
            JsonObject cOut = new JsonObject();
            cOut.addProperty("case", "custom_part_found");
            cOut.addProperty("count", customFound.size());
            ctx.recordReturn("Level.getEntities", cOut);

            // Case 3: cover t == null (type mismatch), intersects == false, predicate == false, and limit hit.
            List<Entity> typeMiss = new ArrayList<>();
            level.getEntities(EntityTypeTest.forClass(Zombie.class), searchBox, e -> true, typeMiss, 10);
            List<Entity> boxMiss = new ArrayList<>();
            level.getEntities(EntityTypeTest.forClass(Entity.class), farBox, e -> true, boxMiss, 10);
            List<Entity> predMiss = new ArrayList<>();
            level.getEntities(EntityTypeTest.forClass(Entity.class), searchBox, e -> false, predMiss, 10);
            List<Entity> limited = new ArrayList<>();
            level.getEntities(EntityTypeTest.forClass(Entity.class), searchBox,
                    e -> e instanceof PartEntity<?>, limited, 1);

            JsonObject covOut = new JsonObject();
            covOut.addProperty("case", "branch_coverage");
            covOut.addProperty("typeMissCount", typeMiss.size());
            covOut.addProperty("boxMissCount", boxMiss.size());
            covOut.addProperty("predMissCount", predMiss.size());
            covOut.addProperty("limitedCount", limited.size());
            ctx.recordReturn("Level.getEntities", covOut);
        } finally {
            host.discard();
            dragon.discard();
        }
    }
}
