package io.github.lijiahua1024.rotcennoc.compatfixture.forgeprobe;

import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.fml.common.Mod;

/** Compat-judge fixture: a Forge mod that halves the damage pigs take. */
@Mod("compat_fixture_forgeprobe")
public final class ForgeProbeMod {
    public ForgeProbeMod() {
        MinecraftForge.EVENT_BUS.addListener((LivingHurtEvent event) -> {
            if (event.getEntity() instanceof Pig) {
                event.setAmount(event.getAmount() / 2.0F);
            }
        });
    }
}
