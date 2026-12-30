package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.PortalInfo;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ITeleporter;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/** Entity#changeDimension (m_5489_) to the End with random entity and travel event decision. */
final class EntityDimensionCases implements RandomCases.CaseExecutor {
    /** Custom ITeleporter whose placeEntity runs vanilla reposition logic with isVanilla=false. */
    private static final ITeleporter T27_CUSTOM_FALSE_TELEPORTER = new ITeleporter() {
        @Override
        public PortalInfo getPortalInfo(Entity entity, ServerLevel destWorld,
                                        Function<ServerLevel, PortalInfo> defaultPortalInfo) {
            return defaultPortalInfo.apply(destWorld);
        }

        @Override
        public Entity placeEntity(Entity entity, ServerLevel currentWorld, ServerLevel destWorld, float yaw,
                                  Function<Boolean, Entity> repositionEntity) {
            return repositionEntity.apply(Boolean.FALSE);
        }
    };

    private final MinecraftServer server;
    private final ServerLevel level;
    private final CaseRecorder rec;

    private UUID activeUuid;
    private JsonObject activeSpec;
    private boolean watchingTravel;

    private final Consumer<EntityTravelToDimensionEvent> onTravel = event -> travel(event);

    EntityDimensionCases(MinecraftServer server, ServerLevel level, CaseRecorder rec) {
        this.server = server;
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void open() {
        MinecraftForge.EVENT_BUS.addListener(onTravel);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onTravel);
        activeUuid = null;
        activeSpec = null;
        watchingTravel = false;
    }

    private void travel(EntityTravelToDimensionEvent event) {
        if (!watchingTravel || activeUuid == null || !activeUuid.equals(event.getEntity().getUUID())) {
            return;
        }
        if (activeSpec.get("cancel").getAsBoolean()) {
            event.setCanceled(true);
        }
        JsonObject data = new JsonObject();
        data.addProperty("dimension", event.getDimension().location().toString());
        data.addProperty("canceled", event.isCanceled());
        rec.event("EntityTravelToDimensionEvent", data);
    }

    @Override
    public void run(JsonObject c) {
        BlockPos pos = CaseRecorder.pos(c.get("pos"));
        String sourceName = c.has("source") ? c.get("source").getAsString() : "overworld";
        ServerLevel sourceLevel = switch (sourceName) {
            case "overworld" -> level;
            case "end" -> server.getLevel(Level.END);
            case "nether" -> server.getLevel(Level.NETHER);
            default -> throw new IllegalArgumentException("Unknown source dimension: " + sourceName);
        };
        Entity entity = EntityCaseSupport.create(sourceLevel, c.get("entity").getAsString());
        if ("end".equals(sourceName)) {
            entity.setPos(0.5, 80.5, 0.5);
        } else {
            entity.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        }
        if (entity instanceof Mob mob) {
            mob.setNoAi(true);
        }
        entity.setNoGravity(true);
        sourceLevel.addFreshEntity(entity);
        String destName = c.has("dest") ? c.get("dest").getAsString() : "end";
        ServerLevel dest = switch (destName) {
            case "overworld" -> level;
            case "nether" -> server.getLevel(Level.NETHER);
            case "end" -> server.getLevel(Level.END);
            default -> throw new IllegalArgumentException("Unknown destination dimension: " + destName);
        };
        if (c.has("removed") && c.get("removed").getAsBoolean()) {
            entity.discard();
        }

        activeUuid = entity.getUUID();
        activeSpec = c;
        watchingTravel = true;
        Entity[] returned = new Entity[1];
        JsonObject out = new JsonObject();
        String teleporterKind = c.has("teleporter") ? c.get("teleporter").getAsString() : "vanilla";
        out.addProperty("outcome", CaseRecorder.outcome(() -> returned[0] = switch (teleporterKind) {
            case "vanilla" -> entity.changeDimension(dest);
            case "t27_custom_false" -> entity.changeDimension(dest, T27_CUSTOM_FALSE_TELEPORTER);
            default -> throw new IllegalArgumentException("Unknown teleporter: " + teleporterKind);
        }));
        watchingTravel = false;
        activeUuid = null;
        activeSpec = null;
        out.addProperty("returnedNull", returned[0] == null);
        out.addProperty("aliveAfter", !entity.isRemoved());
        out.addProperty("destDim", returned[0] == null ? "null" : returned[0].level().dimension().location().toString());
        out.addProperty("returnedSameUuid", returned[0] != null && returned[0].getUUID().equals(entity.getUUID()));
        out.addProperty("returnedDifferentInstance", returned[0] != null && returned[0] != entity);
        rec.result("Entity.changeDimension", out);

        if (returned[0] != null && !returned[0].isRemoved()) {
            returned[0].discard();
        }
        if (!entity.isRemoved()) {
            entity.discard();
        }
    }
}
