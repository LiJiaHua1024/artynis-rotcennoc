package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;

/**
 * Q0577: {@code net/minecraft/server/level/ServerLevel$EntityCallbacks#m_141981_} (onTrackingEnd).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/server/level/ServerLevel.java.patch}:
 * <ul>
 *   <li>#19.1: {@code if (entity.isMultipartEntity()) { for (PartEntity<?> part : entity.getParts()) ... }}</li>
 *   <li>#19.2: {@code entity.onRemovedFromWorld(); MinecraftForge.EVENT_BUS.post(new EntityLeaveLevelEvent(...));}</li>
 * </ul>
 */
public final class Q0577Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0577";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final Entity[] activeEntity = new Entity[]{null};

        Pig normalPig = new Pig(EntityType.PIG, level);
        normalPig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        final PartEntity<?>[] partsHolder = new PartEntity<?>[1];
        Pig multipartPig = new Pig(EntityType.PIG, level) {
            @Override
            public boolean isMultipartEntity() {
                return true;
            }

            @Override
            public PartEntity<?>[] getParts() {
                return partsHolder;
            }
        };
        multipartPig.setPos(QuestionArena.ORIGIN.getX() + 2.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        PartEntity<Pig> part = new PartEntity<Pig>(multipartPig) {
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
        partsHolder[0] = part;

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityLeaveLevelEvent event) -> {
                if (event.getEntity() != activeEntity[0]) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("entityType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString());
                ev.addProperty("dimension", event.getLevel().dimension().location().toString());
                ev.addProperty("isAddedToWorldDuringEvent", event.getEntity().isAddedToWorld());
                ctx.recordEvent("EntityLeaveLevelEvent", ev);
            });

            // Case 1: Non-multipart entity (isMultipartEntity() == false) -> fires onRemovedFromWorld + EntityLeaveLevelEvent.
            currentCase[0] = "normal_pig_leave";
            activeEntity[0] = normalPig;
            boolean addedNormal = level.addFreshEntity(normalPig);
            boolean inWorldBeforeNormal = normalPig.isAddedToWorld();
            normalPig.discard();
            boolean inWorldAfterNormal = normalPig.isAddedToWorld();

            JsonObject normalOut = new JsonObject();
            normalOut.addProperty("case", currentCase[0]);
            normalOut.addProperty("added", addedNormal);
            normalOut.addProperty("inWorldBefore", inWorldBeforeNormal);
            normalOut.addProperty("inWorldAfter", inWorldAfterNormal);
            ctx.recordReturn("EntityCallbacks.onTrackingEnd", normalOut);

            // Case 2: Non-EnderDragon multipart entity (isMultipartEntity() == true) -> cleans up dragonParts + #19.2.
            currentCase[0] = "multipart_pig_leave";
            activeEntity[0] = multipartPig;
            boolean addedMulti = level.addFreshEntity(multipartPig);
            boolean inWorldBeforeMulti = multipartPig.isAddedToWorld();
            boolean partInCollectionBefore = level.getPartEntities().contains(part);
            boolean partLookupBefore = level.getEntity(part.getId()) == part;
            multipartPig.discard();
            boolean inWorldAfterMulti = multipartPig.isAddedToWorld();
            boolean partInCollectionAfter = level.getPartEntities().contains(part);
            boolean partLookupAfter = level.getEntity(part.getId()) == part;

            JsonObject multiOut = new JsonObject();
            multiOut.addProperty("case", currentCase[0]);
            multiOut.addProperty("added", addedMulti);
            multiOut.addProperty("inWorldBefore", inWorldBeforeMulti);
            multiOut.addProperty("inWorldAfter", inWorldAfterMulti);
            multiOut.addProperty("partInCollectionBefore", partInCollectionBefore);
            multiOut.addProperty("partLookupBefore", partLookupBefore);
            multiOut.addProperty("partInCollectionAfter", partInCollectionAfter);
            multiOut.addProperty("partLookupAfter", partLookupAfter);
            ctx.recordReturn("EntityCallbacks.onTrackingEnd", multiOut);
        } finally {
            activeEntity[0] = null;
            if (!normalPig.isRemoved()) {
                normalPig.discard();
            }
            if (!multipartPig.isRemoved()) {
                multipartPig.discard();
            }
        }
    }
}
