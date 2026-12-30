package io.github.lijiahua1024.rotcennoc.testmods.levelrenderer;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

final class ProbeWorld {
    private ProbeWorld() {
    }

    static void launchFlatWorld(Minecraft mc, String worldName, long seed) {
        LevelSettings settings = new LevelSettings(
                worldName, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                true, new GameRules(), WorldDataConfiguration.DEFAULT);
        WorldOptions options = new WorldOptions(seed, false, false);
        mc.createWorldOpenFlows().createFreshLevel(
                worldName, settings, options,
                regAccess -> regAccess.registryOrThrow(Registries.WORLD_PRESET)
                        .getHolderOrThrow(WorldPresets.FLAT)
                        .value()
                        .createWorldDimensions());
    }
}
