package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Q0398: {@code net/minecraft/commands/arguments/ResourceLocationArgument#getRecipe}.
 *
 * <p>Covers {@code ResourceLocationArgument.java.patch#2.1}: reading
 * {@code context.getSource().getRecipeManager()} instead of {@code context.getSource().getServer().getRecipeManager()}.
 */
public final class Q0398Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RECIPE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0398_custom_recipe");

    @Override
    public String questionId() {
        return "Q0398";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Recipe<Container> dummyRecipe = new Recipe<>() {
            @Override
            public boolean matches(Container c, Level l) {
                return false;
            }

            @Override
            public ItemStack assemble(Container c, RegistryAccess r) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean canCraftInDimensions(int w, int h) {
                return true;
            }

            @Override
            public ItemStack getResultItem(RegistryAccess r) {
                return ItemStack.EMPTY;
            }

            @Override
            public ResourceLocation getId() {
                return CUSTOM_RECIPE_ID;
            }

            @Override
            public RecipeSerializer<?> getSerializer() {
                return null;
            }

            @Override
            public RecipeType<?> getType() {
                return RecipeType.CRAFTING;
            }
        };

        RecipeManager customManager = new RecipeManager();
        customManager.replaceRecipes(List.of(dummyRecipe));

        CommandSourceStack customSource = new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, level, 2,
                "q0398", Component.literal("q0398"), server, null) {
            @Override
            public RecipeManager getRecipeManager() {
                return customManager;
            }
        };

        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        final String[] foundId = new String[]{"NONE"};
        final boolean[] threwMissing = new boolean[]{false};
        dispatcher.register(Commands.literal("q0398")
                .then(Commands.argument("recipe", StringArgumentType.greedyString())
                        .executes((CommandContext<CommandSourceStack> c) -> {
                            String raw = StringArgumentType.getString(c, "recipe");
                            CommandContext<CommandSourceStack> fake = c;
                            try {
                                Recipe<?> r = ResourceLocationArgument.getRecipe(
                                        new CommandContext<>(
                                                fake.getSource(),
                                                fake.getInput(),
                                                java.util.Map.of("recipe",
                                                        new com.mojang.brigadier.context.ParsedArgument<>(
                                                                0, raw.length(), new ResourceLocation(raw))),
                                                fake.getCommand(),
                                                fake.getRootNode(),
                                                fake.getNodes(),
                                                fake.getRange(),
                                                fake.getChild(),
                                                fake.getRedirectModifier(),
                                                fake.isForked()),
                                        "recipe");
                                foundId[0] = r.getId().toString();
                            } catch (CommandSyntaxException missing) {
                                threwMissing[0] = true;
                            }
                            return 1;
                        })));

        try {
            dispatcher.execute("q0398 " + CUSTOM_RECIPE_ID, customSource);
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("Unexpected command dispatch failure in Q0398", e);
        }
        JsonObject customOut = new JsonObject();
        customOut.addProperty("case", "custom_recipe_manager");
        customOut.addProperty("foundId", foundId[0]);
        customOut.addProperty("threwMissing", threwMissing[0]);
        ctx.recordReturn("ResourceLocationArgument.getRecipe", customOut);

        foundId[0] = "NONE";
        threwMissing[0] = false;
        try {
            dispatcher.execute("q0398 rotcennoc_testmod:q0398_missing", customSource);
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("Unexpected command dispatch failure in Q0398", e);
        }
        JsonObject missOut = new JsonObject();
        missOut.addProperty("case", "missing_recipe");
        missOut.addProperty("foundId", foundId[0]);
        missOut.addProperty("threwMissing", threwMissing[0]);
        ctx.recordReturn("ResourceLocationArgument.getRecipe", missOut);
    }
}
