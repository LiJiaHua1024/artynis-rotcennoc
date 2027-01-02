package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.PortalInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.ITeleporter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * Q0853: {@code net/minecraft/world/entity/item/ItemEntity#m_5489_}
 * (superseded by {@code changeDimension(ServerLevel, ITeleporter)}).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/item/ItemEntity.java.patch#13.1}:
 * overriding {@code changeDimension(ServerLevel, ITeleporter)} so item entities merge with
 * neighboring item entities after teleporting with a custom {@link ITeleporter}.
 */
public final class Q0853Scenario implements QuestionScenario {
    private static final BlockPos END_POS = new BlockPos(0, 80, 0);
    private static final BlockPos END_SPAWN_POS = new BlockPos(100, 49, 0);

    @Override
    public String questionId() {
        return "Q0853";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerLevel end = server.getLevel(Level.END);
        if (end == null) {
            throw new IllegalStateException("End dimension not available");
        }
        QuestionArena.ensureArenaLoaded(end, List.of(END_POS, END_SPAWN_POS));

        Vec3 endTarget = new Vec3(END_POS.getX() + 0.5, END_POS.getY() + 0.5, END_POS.getZ() + 0.5);
        AABB endBox = new AABB(
                END_POS.getX() - 4.0, END_POS.getY() - 4.0, END_POS.getZ() - 4.0,
                END_POS.getX() + 5.0, END_POS.getY() + 5.0, END_POS.getZ() + 5.0);
        AABB endSpawnBox = new AABB(94.0, 45.0, -6.0, 106.0, 56.0, 6.0);

        ITeleporter fixedTeleporter = new ITeleporter() {
            @Override
            public PortalInfo getPortalInfo(Entity entity, ServerLevel destWorld,
                                            Function<ServerLevel, PortalInfo> defaultPortalInfo) {
                return new PortalInfo(endTarget, Vec3.ZERO, 0.0f, 0.0f);
            }

            @Override
            public Entity placeEntity(Entity entity, ServerLevel currentWorld, ServerLevel destWorld, float yaw,
                                      Function<Boolean, Entity> repositionEntity) {
                return repositionEntity.apply(Boolean.FALSE);
            }
        };

        ITeleporter cancelTeleporter = new ITeleporter() {
            @Override
            public PortalInfo getPortalInfo(Entity entity, ServerLevel destWorld,
                                            Function<ServerLevel, PortalInfo> defaultPortalInfo) {
                return null;
            }
        };

        ItemEntity neighbor = null;
        ItemEntity incoming1 = null;
        ItemEntity incoming2 = null;
        ItemEntity incoming3 = null;
        Entity moved1 = null;
        Entity moved2 = null;
        Entity moved3 = null;

        try {
            clearItems(end, endBox);
            clearItems(end, endSpawnBox);

            // Case 1: Custom ITeleporter places an incoming 3-apple ItemEntity onto an existing 5-apple ItemEntity.
            // On Forge, ItemEntity#changeDimension(ServerLevel, ITeleporter) merges them into one stack of 8.
            // On revert, ItemEntity does not override the 2-arg overload, so mergeWithNeighbours() is skipped.
            neighbor = createStillItem(end, endTarget.x, endTarget.y, endTarget.z, new ItemStack(Items.APPLE, 5));
            incoming1 = createStillItem(level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY() + 0.5,
                    QuestionArena.ORIGIN.getZ() + 0.5, new ItemStack(Items.APPLE, 3));
            moved1 = incoming1.changeDimension(end, fixedTeleporter);

            List<Integer> counts1 = collectAliveCounts(end, endBox);
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", "custom_teleporter_merge");
            out1.addProperty("returnedItemEntity", moved1 instanceof ItemEntity);
            out1.addProperty("movedRemovedAfter", moved1 != null && moved1.isRemoved());
            out1.addProperty("neighborCountAfter", neighbor.getItem().getCount());
            out1.addProperty("aliveItemCount", counts1.size());
            out1.add("aliveStackCounts", toJsonArray(counts1));
            ctx.recordReturn("ItemEntity.changeDimension", out1);

            // Case 2: Custom ITeleporter returning null PortalInfo -> returns null (non-ItemEntity branch).
            incoming2 = createStillItem(level, QuestionArena.ORIGIN.getX() + 1.5, QuestionArena.ORIGIN.getY() + 0.5,
                    QuestionArena.ORIGIN.getZ() + 0.5, new ItemStack(Items.APPLE, 2));
            moved2 = incoming2.changeDimension(end, cancelTeleporter);
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "custom_teleporter_null_portal");
            out2.addProperty("returnedNull", moved2 == null);
            out2.addProperty("sourceAlive", !incoming2.isRemoved());
            ctx.recordReturn("ItemEntity.changeDimension", out2);

            // Case 3: Vanilla 1-arg changeDimension(ServerLevel) delegates through Forge overload.
            incoming3 = createStillItem(level, QuestionArena.ORIGIN.getX() + 2.5, QuestionArena.ORIGIN.getY() + 0.5,
                    QuestionArena.ORIGIN.getZ() + 0.5, new ItemStack(Items.GOLD_INGOT, 4));
            moved3 = incoming3.changeDimension(end);
            JsonObject out3 = new JsonObject();
            out3.addProperty("case", "vanilla_one_arg");
            out3.addProperty("returnedItemEntity", moved3 instanceof ItemEntity);
            out3.addProperty("destDim", moved3 == null ? "null" : moved3.level().dimension().location().toString());
            out3.addProperty("returnedCount", moved3 instanceof ItemEntity ie ? ie.getItem().getCount() : 0);
            ctx.recordReturn("ItemEntity.changeDimension", out3);
        } finally {
            discardIfAlive(moved1);
            discardIfAlive(moved2);
            discardIfAlive(moved3);
            discardIfAlive(neighbor);
            discardIfAlive(incoming1);
            discardIfAlive(incoming2);
            discardIfAlive(incoming3);
            clearItems(end, endBox);
            clearItems(end, endSpawnBox);
        }
    }

    private static ItemEntity createStillItem(ServerLevel targetLevel, double x, double y, double z, ItemStack stack) {
        ItemEntity entity = new ItemEntity(targetLevel, x, y, z, stack);
        entity.setDeltaMovement(Vec3.ZERO);
        entity.setNoGravity(true);
        targetLevel.addFreshEntity(entity);
        return entity;
    }

    private static List<Integer> collectAliveCounts(ServerLevel targetLevel, AABB box) {
        List<Integer> counts = new ArrayList<>();
        for (ItemEntity item : targetLevel.getEntitiesOfClass(ItemEntity.class, box)) {
            if (!item.isRemoved()) {
                counts.add(item.getItem().getCount());
            }
        }
        Collections.sort(counts);
        return counts;
    }

    private static JsonArray toJsonArray(List<Integer> list) {
        JsonArray arr = new JsonArray();
        for (int v : list) {
            arr.add(v);
        }
        return arr;
    }

    private static void clearItems(ServerLevel targetLevel, AABB box) {
        for (ItemEntity item : targetLevel.getEntitiesOfClass(ItemEntity.class, box)) {
            item.discard();
        }
    }

    private static void discardIfAlive(Entity entity) {
        if (entity != null && !entity.isRemoved()) {
            entity.discard();
        }
    }
}
