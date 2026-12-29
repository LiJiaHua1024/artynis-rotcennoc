package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestItemHandlerBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** HopperBlockEntity#suckInItems (m_155552_) with Forge item handler, chest and loose item sources. */
final class HopperSuckCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    HopperSuckCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        BlockPos pos = CaseRecorder.pos(c.get("pos"));
        BlockPos above = pos.above();
        AABB box = new AABB(above).inflate(2.0);
        clearRegionEntities(level, box);
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(above, Blocks.AIR.defaultBlockState(), 3);
        String kind = c.get("above").getAsString();
        if ("handler".equals(kind)) {
            level.setBlock(above, TestMod.TEST_ITEM_HANDLER_BLOCK.get().defaultBlockState(), 3);
        } else if ("chest".equals(kind)) {
            level.setBlock(above, Blocks.CHEST.defaultBlockState(), 3);
        }
        level.setBlock(pos, Blocks.HOPPER.defaultBlockState(), 3);
        HopperBlockEntity hopper = (HopperBlockEntity) level.getBlockEntity(pos);
        if (!c.get("hopper").isJsonNull()) {
            JsonObject h = c.getAsJsonObject("hopper");
            hopper.setItem(0, new ItemStack(CaseRecorder.item(h.get("item")), h.get("count").getAsInt()));
        }
        TestItemHandlerBlockEntity handlerBe = null;
        if ("handler".equals(kind)) {
            handlerBe = (TestItemHandlerBlockEntity) level.getBlockEntity(above);
            if (!c.get("handler").isJsonNull()) {
                JsonObject h = c.getAsJsonObject("handler");
                int count = h.get("count").getAsInt();
                if (count > 0) {
                    handlerBe.getHandler().setStackInSlot(0, new ItemStack(CaseRecorder.item(h.get("item")), count));
                }
            }
        }
        if ("chest".equals(kind) && !c.get("chest").isJsonNull()
                && level.getBlockEntity(above) instanceof ChestBlockEntity chest) {
            for (JsonElement e : c.getAsJsonArray("chest")) {
                JsonObject eo = e.getAsJsonObject();
                chest.setItem(eo.get("slot").getAsInt(),
                        new ItemStack(CaseRecorder.item(eo.get("item")), eo.get("count").getAsInt()));
            }
        }
        ItemEntity loose = null;
        if (!c.get("loose").isJsonNull()) {
            JsonObject l = c.getAsJsonObject("loose");
            loose = new ItemEntity(level, above.getX() + 0.5, above.getY() + 0.25, above.getZ() + 0.5,
                    new ItemStack(CaseRecorder.item(l.get("item")), l.get("count").getAsInt()));
            loose.setNoGravity(true);
            loose.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(loose);
        }

        JsonObject out = new JsonObject();
        boolean[] sucked = new boolean[1];
        out.addProperty("outcome", CaseRecorder.outcome(
                () -> sucked[0] = HopperBlockEntity.suckInItems(level, hopper)));
        out.addProperty("sucked", sucked[0]);
        out.add("hopper", NbtJson.itemStack(hopper.getItem(0)));
        if (handlerBe != null) {
            out.add("handler", NbtJson.itemStack(handlerBe.getHandler().getStackInSlot(0)));
        }
        if (level.getBlockEntity(above) instanceof ChestBlockEntity chest) {
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < chest.getContainerSize(); i++) {
                if (!chest.getItem(i).isEmpty()) {
                    rows.add(i + ":" + NbtJson.itemStack(chest.getItem(i)));
                }
            }
            out.addProperty("chest", String.join(";", rows));
        }
        if (loose != null) {
            out.addProperty("looseAlive", !loose.isRemoved());
            out.add("looseStack", NbtJson.itemStack(loose.isRemoved() ? ItemStack.EMPTY : loose.getItem()));
        }
        rec.result("HopperBlockEntity.suckInItems", out);

        if (loose != null && !loose.isRemoved()) {
            loose.discard();
        }
        clearRegionEntities(level, box);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(above, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), 3);
    }

    private static void clearRegionEntities(ServerLevel level, AABB box) {
        for (Entity e : level.getEntities((Entity) null, box, ent -> ent instanceof ItemEntity || ent instanceof ExperienceOrb)) {
            e.discard();
        }
    }
}
