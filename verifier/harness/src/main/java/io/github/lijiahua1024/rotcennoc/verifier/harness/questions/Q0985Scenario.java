package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerSynchronizer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Q0985: {@code net/minecraft/world/inventory/AbstractContainerMenu#synchronizeSlotToRemote}.
 *
 * <p>Covers {@code AbstractContainerMenu.java.patch#2.1}:
 * {@code if (!remoteStack.equals(stack, true))} skipping redundant slot syncs when only
 * non-shared NBT changes.
 */
public final class Q0985Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0985";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        SimpleContainer container = new SimpleContainer(1);
        final int[] syncCalls = new int[]{0};

        AbstractContainerMenu menu = new AbstractContainerMenu(null, 1) {
            {
                this.addSlot(new Slot(container, 0, 0, 0));
            }

            @Override
            public ItemStack quickMoveStack(Player player, int index) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean stillValid(Player player) {
                return true;
            }
        };

        menu.setSynchronizer(new ContainerSynchronizer() {
            @Override
            public void sendInitialData(AbstractContainerMenu m, NonNullList<ItemStack> items, ItemStack carried, int[] data) {
            }

            @Override
            public void sendSlotChange(AbstractContainerMenu m, int slot, ItemStack stack) {
                syncCalls[0]++;
            }

            @Override
            public void sendCarriedChange(AbstractContainerMenu m, ItemStack stack) {
            }

            @Override
            public void sendDataChange(AbstractContainerMenu m, int id, int value) {
            }
        });

        // Initial sync: item with secret=1, visible=1.
        ItemStack initial = new ItemStack(TestMod.TEST_SHARE_TAG_ITEM.get());
        CompoundTag tag1 = new CompoundTag();
        tag1.putInt("secret", 1);
        tag1.putInt("visible", 1);
        initial.setTag(tag1);
        container.setItem(0, initial);
        menu.broadcastChanges();
        int afterInitial = syncCalls[0];

        // Change only "secret" (stripped by TestShareTagItem#getShareTag): Forge skips sync (#2.1).
        syncCalls[0] = 0;
        ItemStack secretChanged = new ItemStack(TestMod.TEST_SHARE_TAG_ITEM.get());
        CompoundTag tag2 = new CompoundTag();
        tag2.putInt("secret", 2);
        tag2.putInt("visible", 1);
        secretChanged.setTag(tag2);
        container.setItem(0, secretChanged);
        menu.broadcastChanges();
        int afterSecretOnly = syncCalls[0];

        // Change "visible": Forge must sync.
        syncCalls[0] = 0;
        ItemStack visibleChanged = new ItemStack(TestMod.TEST_SHARE_TAG_ITEM.get());
        CompoundTag tag3 = new CompoundTag();
        tag3.putInt("secret", 2);
        tag3.putInt("visible", 9);
        visibleChanged.setTag(tag3);
        container.setItem(0, visibleChanged);
        menu.broadcastChanges();
        int afterVisibleChange = syncCalls[0];

        JsonObject out = new JsonObject();
        out.addProperty("afterInitial", afterInitial);
        out.addProperty("afterSecretOnly", afterSecretOnly);
        out.addProperty("afterVisibleChange", afterVisibleChange);
        ctx.recordReturn("AbstractContainerMenu.synchronizeSlotToRemote", out);
    }
}
