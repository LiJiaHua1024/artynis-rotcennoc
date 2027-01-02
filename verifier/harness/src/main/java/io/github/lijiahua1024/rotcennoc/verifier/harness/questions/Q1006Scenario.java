package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1006: {@code net/minecraft/world/inventory/ResultSlot#m_142406_} (onTake).
 *
 * <p>Covers both changes in {@code patches/net/minecraft/world/inventory/ResultSlot.java.patch#2}:
 * <ul>
 *   <li>#2.1: {@code ForgeHooks.setCraftingPlayer(player)}</li>
 *   <li>#2.2: {@code ForgeHooks.setCraftingPlayer(null)}</li>
 * </ul>
 */
public final class Q1006Scenario implements QuestionScenario {
    private static final ResourceLocation PROBE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1006_crafting_player_probe");

    @Override
    public String questionId() {
        return "Q1006";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item probeItem = getOrRegisterProbeItem();
        Player player = QuestionArena.createFakePlayer(
                server, level, "Q1006Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        AbstractContainerMenu dummyMenu = new AbstractContainerMenu(null, 0) {
            @Override
            public ItemStack quickMoveStack(Player p, int index) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean stillValid(Player p) {
                return true;
            }
        };

        // Measure exact getItem() call count used by getRecipeFor matching minecraft:stick (2 OAK_PLANKS vertically).
        final int[] measureCalls = new int[]{0};
        CraftingContainer measureGrid = new TransientCraftingContainer(dummyMenu, 2, 2) {
            @Override
            public ItemStack getItem(int slot) {
                measureCalls[0]++;
                if (slot == 0 || slot == 2) {
                    return new ItemStack(Items.OAK_PLANKS);
                }
                return ItemStack.EMPTY;
            }
        };
        boolean matchedStick = level.getRecipeManager()
                .getRecipeFor(RecipeType.CRAFTING, measureGrid, level).isPresent();
        int matchCallCount = measureCalls[0];

        // During onTake: match minecraft:stick first, then return probeItem during getRemainingItems().
        final int[] takeCalls = new int[]{0};
        CraftingContainer craftSlots = new TransientCraftingContainer(dummyMenu, 2, 2) {
            @Override
            public ItemStack getItem(int slot) {
                int call = takeCalls[0]++;
                if (call < matchCallCount) {
                    return (slot == 0 || slot == 2) ? new ItemStack(Items.OAK_PLANKS) : ItemStack.EMPTY;
                }
                if (call < matchCallCount + 4) {
                    return slot == 0 ? new ItemStack(probeItem) : ItemStack.EMPTY;
                }
                return ItemStack.EMPTY;
            }
        };
        SimpleContainer resultContainer = new SimpleContainer(1);
        ResultSlot slot = new ResultSlot(player, craftSlots, resultContainer, 0, 0, 0);

        final String[] currentCase = new String[]{"on_take_probe"};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            ForgeHooks.setCraftingPlayer(null);
            slot.onTake(player, new ItemStack(Items.STICK, 4));
            Player afterPlayer = ForgeHooks.getCraftingPlayer();

            JsonObject out = new JsonObject();
            out.addProperty("matchedStick", matchedStick);
            out.addProperty("craftingPlayerNullAfter", afterPlayer == null);
            ctx.recordReturn("ResultSlot.onTake", out);
        } finally {
            ForgeHooks.setCraftingPlayer(null);
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterProbeItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(PROBE_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(PROBE_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean hasCraftingRemainingItem(ItemStack stack) {
                    return true;
                }

                @Override
                public ItemStack getCraftingRemainingItem(ItemStack itemStack) {
                    Player craftingPlayer = ForgeHooks.getCraftingPlayer();
                    TestHooks.emit("Q1006.getCraftingRemainingItem",
                            "hasCraftingPlayer", craftingPlayer != null,
                            "playerName", craftingPlayer == null ? "null" : craftingPlayer.getGameProfile().getName());
                    return ItemStack.EMPTY;
                }
            };
            itemReg.register(PROBE_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
