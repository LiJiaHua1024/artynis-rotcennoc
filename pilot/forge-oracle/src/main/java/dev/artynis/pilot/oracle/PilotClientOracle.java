package dev.artynis.pilot.oracle;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import org.lwjgl.glfw.GLFW;

public class PilotClientOracle {
    private static boolean worldLaunchStarted = false;
    private static boolean s5Done = false;
    private static int inWorldTicks = 0;

    public static class PilotDummyScreen extends Screen {
        public PilotDummyScreen() {
            super(Component.literal("Pilot S5 Target Screen"));
        }
    }

    public static void init() {
        MinecraftForge.EVENT_BUS.addListener(PilotClientOracle::onRegisterClientCommands);
        MinecraftForge.EVENT_BUS.addListener(PilotClientOracle::onClientTick);
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("pilot_open").executes(ctx -> {
                    Minecraft.getInstance().setScreen(new PilotDummyScreen());
                    return 1;
                })
        );
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (!"client".equals(System.getProperty("pilot.oracle.mode"))) return;
        if (s5Done) return;

        Minecraft mc = Minecraft.getInstance();
        if (!worldLaunchStarted && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            worldLaunchStarted = true;
            String worldName = "pilot_s5_" + System.currentTimeMillis();
            LevelSettings settings = new LevelSettings(
                    worldName, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                    true, new GameRules(), WorldDataConfiguration.DEFAULT
            );
            mc.createWorldOpenFlows().createFreshLevel(
                    worldName, settings, new WorldOptions(12345L, false, false),
                    regAccess -> regAccess.registryOrThrow(Registries.WORLD_PRESET)
                            .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions()
            );
            return;
        }

        if (mc.player != null && mc.level != null && mc.getOverlay() == null) {
            if (++inWorldTicks < 10) return;
            s5Done = true;
            JsonObject root = new JsonObject();
            root.addProperty("environment", "true-forge-47.4.32-client");
            JsonObject s5 = new JsonObject();
            try {
                // Case 1: Command opens a new screen -> ChatScreen must NOT close it
                ChatScreen chatCmd = new ChatScreen("/pilot_open");
                mc.setScreen(chatCmd);
                chatCmd.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
                Screen afterCmd = mc.screen;
                boolean keptNewScreen = afterCmd instanceof PilotDummyScreen;

                // Case 2: Normal chat message -> ChatScreen closes normally
                ChatScreen chatNormal = new ChatScreen("pilot_normal_msg");
                mc.setScreen(chatNormal);
                chatNormal.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
                Screen afterNormal = mc.screen;
                boolean closedOnNormal = (afterNormal == null);

                s5.addProperty("pass", keptNewScreen && closedOnNormal);
                s5.addProperty("after_command_screen", afterCmd != null ? afterCmd.getClass().getName() : "null");
                s5.addProperty("kept_new_screen", keptNewScreen);
                s5.addProperty("after_normal_screen", afterNormal != null ? afterNormal.getClass().getName() : "null");
                s5.addProperty("closed_on_normal", closedOnNormal);
                root.add("S5", s5);
                root.addProperty("error", "");
            } catch (Throwable t) {
                PilotOracleMod.LOGGER.error("Oracle client S5 failed", t);
                s5.addProperty("pass", false);
                root.add("S5", s5);
                root.addProperty("error", t.toString());
            } finally {
                PilotOracleMod.writeResult(root);
                mc.stop();
            }
        }
    }
}
