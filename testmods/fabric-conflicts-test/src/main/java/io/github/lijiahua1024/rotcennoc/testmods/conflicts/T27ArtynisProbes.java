package io.github.lijiahua1024.rotcennoc.testmods.conflicts;

import com.google.common.collect.Multimap;
import net.fabricmc.fabric.api.dimension.v1.FabricDimensions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.portal.PortalInfo;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Task 27 probes executed only on Fabric + Artynis (fabric-actual). Forge types are reached via
 * reflection so fabric-conflicts-test keeps compiling against Fabric API only and pure Fabric
 * never loads Forge classes.
 */
public final class T27ArtynisProbes {
    private static final Logger LOGGER = LoggerFactory.getLogger(FabricConflictsTestMod.MOD_ID);

    private T27ArtynisProbes() {
    }

    public static void run(T27DualAttrItem attrItem, ServerLevel overworld, ServerLevel endLevel) {
        Multimap<Attribute, AttributeModifier> out =
                new ItemStack(attrItem).getAttributeModifiers(EquipmentSlot.MAINHAND);
        boolean hasForgeAndFabric = out != null
                && out.containsEntry(Attributes.ATTACK_DAMAGE, T27DualAttrItem.MOD_FORGE)
                && out.containsEntry(Attributes.ARMOR, T27DualAttrItem.MOD_EXTRA);
        if (!hasForgeAndFabric) {
            throw new IllegalStateException("t27 attr probe unexpected merged modifiers: " + out);
        }

        boolean dimCancelled = runCancelledFabricTeleport(overworld, endLevel);
        LOGGER.info("[t27] Artynis probes done: attrMergedSize={} dimCancelledReturnedNull={}",
                out.size(), dimCancelled);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean runCancelledFabricTeleport(ServerLevel overworld, ServerLevel endLevel) {
        Pig pig = EntityType.PIG.create(overworld);
        if (pig == null) {
            throw new IllegalStateException("t27 failed to create pig for cancelled Fabric teleport probe");
        }
        pig.setPos(overworld.getSharedSpawnPos().getX() + 0.5, overworld.getSharedSpawnPos().getY() + 5.0,
                overworld.getSharedSpawnPos().getZ() + 0.5);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        overworld.addFreshEntity(pig);
        UUID targetUuid = pig.getUUID();
        PortalInfo target = new PortalInfo(new Vec3(150.5, 80.0, 150.5), Vec3.ZERO, 0.0F, 0.0F);

        Object bus = null;
        Consumer<Object> listener = null;
        try {
            Class<?> mcForge = Class.forName("net.minecraftforge.common.MinecraftForge");
            bus = mcForge.getField("EVENT_BUS").get(null);
            Class<?> eventBusIface = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
            Class<?> travelEventCls = Class.forName("net.minecraftforge.event.entity.EntityTravelToDimensionEvent");
            Class<?> priorityCls = Class.forName("net.minecraftforge.eventbus.api.EventPriority");
            Object normal = Enum.valueOf((Class) priorityCls, "NORMAL");

            listener = ev -> {
                try {
                    Object entityObj = travelEventCls.getMethod("getEntity").invoke(ev);
                    if (entityObj instanceof Entity e && targetUuid.equals(e.getUUID())) {
                        travelEventCls.getMethod("setCanceled", boolean.class).invoke(ev, true);
                    }
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException("t27 Forge travel listener reflection failed", ex);
                }
            };
            findMethod(eventBusIface, "addListener", 4).invoke(bus, normal, true, travelEventCls, listener);
            Entity moved = FabricDimensions.teleport(pig, endLevel, target);
            if (moved != null) {
                throw new IllegalStateException("t27 expected cancelled Forge travel event to null Fabric teleport");
            }
            return true;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("t27 Forge event bus reflection failed", ex);
        } finally {
            if (bus != null && listener != null) {
                try {
                    findMethod(Class.forName("net.minecraftforge.eventbus.api.IEventBus"), "unregister", 1)
                            .invoke(bus, listener);
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException("t27 unregister Forge listener failed", ex);
                }
            }
            if (!pig.isRemoved()) {
                pig.discard();
            }
        }
    }

    private static Method findMethod(Class<?> cls, String name, int paramCount) {
        for (Method m : cls.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == paramCount) {
                return m;
            }
        }
        throw new IllegalStateException("Method not found: " + cls.getName() + "#" + name + "/" + paramCount);
    }
}
