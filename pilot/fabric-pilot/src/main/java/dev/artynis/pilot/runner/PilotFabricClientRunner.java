package dev.artynis.pilot.runner;

import com.google.gson.JsonObject;
import dev.artynis.pilot.probe.PilotModeConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.glfw.GLFW;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class PilotFabricClientRunner implements ClientModInitializer {
    private static boolean worldLaunchStarted = false;
    private static boolean clientTestDone = false;
    private static int inWorldTicks = 0;

    public static class PilotDummyScreen extends Screen {
        public PilotDummyScreen() {
            super(Component.literal("Pilot S5 Target Screen"));
        }
    }

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(
                        ClientCommandManager.literal("pilot_open").executes(ctx -> {
                            Minecraft.getInstance().setScreen(new PilotDummyScreen());
                            return 1;
                        })
                )
        );

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!"client".equals(System.getProperty("pilot.run.side"))) return;
            if (clientTestDone) return;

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
                clientTestDone = true;

                JsonObject root = new JsonObject();
                root.addProperty("environment", "fabric-0.20.1-client");
                root.addProperty("mode", PilotModeConfig.mode());
                root.addProperty("replace_hook", PilotModeConfig.replaceHook());
                root.addProperty("samples", System.getProperty("pilot.samples", "S1,S2,S3,S4,S5"));

                try {
                    // Optionally run S1-S4 on the integrated server too (used in Part 3 combined modpack run)
                    if ("true".equalsIgnoreCase(System.getProperty("pilot.run.all.in.client", "false"))) {
                        IntegratedServer isrv = mc.getSingleplayerServer();
                        if (isrv != null) {
                            CompletableFuture<Void> fut = isrv.submit(() -> PilotFabricRunner.runServerSamplesInto(isrv, root));
                            fut.get(30, TimeUnit.SECONDS);
                        }
                    }

                    // Run S5 on client thread
                    JsonObject s5 = new JsonObject();
                    ChatScreen chatCmd = new ChatScreen("/pilot_open");
                    mc.setScreen(chatCmd);
                    chatCmd.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
                    Screen afterCmd = mc.screen;
                    boolean keptNewScreen = afterCmd instanceof PilotDummyScreen;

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
                    PilotFabricRunner.LOGGER.error("Pilot fabric client test failed", t);
                    root.addProperty("error", t.toString());
                } finally {
                    PilotFabricRunner.writeResult(root);
                    mc.stop();
                }
            }
        });
    }
}
