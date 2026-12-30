package io.github.lijiahua1024.rotcennoc.compatrunner;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Action-only operations a compat script can use (D33, task 30 item 3). */
final class Ops {
    private final ScriptRunner runner;
    private final MinecraftServer server;
    private final ServerLevel level;
    private final long seed;
    private final String playerPrefix;

    Ops(ScriptRunner runner, MinecraftServer server, ServerLevel level, long seed, String playerPrefix) {
        this.runner = runner;
        this.server = server;
        this.level = level;
        this.seed = seed;
        this.playerPrefix = playerPrefix;
    }

    JsonObject run(String op, JsonObject step) throws Exception {
        JsonObject out = new JsonObject();
        switch (op) {
            case "command" -> {
                String command = str(step, "cmd");
                if (command.startsWith("/")) {
                    command = command.substring(1);
                }
                out.addProperty("result", server.getCommands().getDispatcher().execute(command, runner.source(level)));
            }
            case "summon" -> summon(step);
            case "player" -> player(step);
            case "hold" -> hold(step);
            case "use_item" -> {
                ServerPlayer p = serverPlayer(step);
                InteractionHand hand = hand(step);
                out.addProperty("result", p.gameMode.useItem(p, level, p.getItemInHand(hand), hand).name());
            }
            case "use_item_on" -> useItemOn(step, out);
            case "start_using" -> {
                LivingEntity living = living(step, "ref");
                living.startUsingItem(hand(step));
                out.addProperty("using", living.isUsingItem());
            }
            case "stop_using" -> living(step, "ref").stopUsingItem();
            case "release_using" -> living(step, "ref").releaseUsingItem();
            case "attack" -> serverPlayer(step).attack(entity(step, "target"));
            case "interact" -> out.addProperty("result",
                    serverPlayer(step).interactOn(entity(step, "target"), hand(step)).name());
            case "break_block" -> {
                BlockPos pos = blockPos(step.getAsJsonArray("pos"));
                runner.touchedBlocks.add(pos);
                out.addProperty("broken", serverPlayer(step).gameMode.destroyBlock(pos));
            }
            case "move" -> {
                Vec3 to = vec(step.getAsJsonArray("pos"));
                entity(step, "ref").moveTo(to.x, to.y, to.z);
            }
            case "tick" -> out.addProperty("count", step.get("count").getAsInt());
            default -> throw new IllegalArgumentException("unknown op " + op);
        }
        return out;
    }

    private void summon(JsonObject step) throws Exception {
        String ref = str(step, "ref");
        CompoundTag tag = step.has("nbt") ? TagParser.parseTag(str(step, "nbt")) : new CompoundTag();
        tag.putString("id", str(step, "type"));
        Vec3 at = vec(step.getAsJsonArray("pos"));
        float yaw = step.has("yaw") ? step.get("yaw").getAsFloat() : 0.0F;
        Entity entity = EntityType.loadEntityRecursive(tag, level, e -> {
            e.moveTo(at.x, at.y, at.z, yaw, 0.0F);
            return e;
        });
        if (entity == null) {
            throw new IllegalStateException("cannot create entity " + str(step, "type"));
        }
        if (entity instanceof LivingEntity living) {
            living.getRandom().setSeed(seed ^ ref.hashCode());
        }
        if (!level.addFreshEntity(entity)) {
            throw new IllegalStateException("entity was not added: " + ref);
        }
        runner.refs.put(ref, entity);
    }

    private void player(JsonObject step) {
        String ref = str(step, "ref");
        String name = playerPrefix + runner.scriptIndex + "_" + runner.players.size();
        ServerPlayer player = new ServerPlayer(server, level, ScriptRunner.profile(seed, name));
        runner.attach(ref, player);
        String mode = step.has("gamemode") ? str(step, "gamemode") : "survival";
        player.setGameMode(GameType.byName(mode, GameType.SURVIVAL));
        Vec3 at = vec(step.getAsJsonArray("pos"));
        float yaw = step.has("yaw") ? step.get("yaw").getAsFloat() : 0.0F;
        float pitch = step.has("pitch") ? step.get("pitch").getAsFloat() : 0.0F;
        player.moveTo(at.x, at.y, at.z, yaw, pitch);
        player.getRandom().setSeed(seed ^ ref.hashCode());
        runner.players.add(player);
        runner.refs.put(ref, player);
    }

    private void hold(JsonObject step) throws Exception {
        ResourceLocation id = new ResourceLocation(str(step, "item"));
        Item item = BuiltInRegistries.ITEM.getOptional(id)
                .orElseThrow(() -> new IllegalStateException("unknown item " + id));
        ItemStack stack = new ItemStack(item, step.has("count") ? step.get("count").getAsInt() : 1);
        if (step.has("nbt")) {
            stack.setTag(TagParser.parseTag(str(step, "nbt")));
        }
        living(step, "ref").setItemInHand(hand(step), stack);
    }

    private void useItemOn(JsonObject step, JsonObject out) {
        ServerPlayer p = serverPlayer(step);
        InteractionHand hand = hand(step);
        Direction face = Direction.byName(str(step, "face"));
        if (face == null) {
            throw new IllegalArgumentException("unknown face");
        }
        BlockPos pos = blockPos(step.getAsJsonArray("pos"));
        runner.touchedBlocks.add(pos);
        runner.touchedBlocks.add(pos.relative(face));
        Vec3 point = Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        BlockHitResult hit = new BlockHitResult(point, face, pos, false);
        out.addProperty("result", p.gameMode.useItemOn(p, level, p.getItemInHand(hand), hand, hit).name());
    }

    static String str(JsonObject step, String key) {
        return step.get(key).getAsString();
    }

    private static InteractionHand hand(JsonObject step) {
        return "off".equals(str(step, "hand")) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }

    private Vec3 vec(JsonArray a) {
        return new Vec3(runner.origin.getX() + a.get(0).getAsDouble(), runner.origin.getY() + a.get(1).getAsDouble(),
                runner.origin.getZ() + a.get(2).getAsDouble());
    }

    private BlockPos blockPos(JsonArray a) {
        return runner.origin.offset(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    private Entity entity(JsonObject step, String key) {
        Entity found = runner.refs.get(str(step, key));
        if (found == null) {
            throw new IllegalStateException("unknown ref " + str(step, key));
        }
        return found;
    }

    private LivingEntity living(JsonObject step, String key) {
        if (entity(step, key) instanceof LivingEntity living) {
            return living;
        }
        throw new IllegalStateException(str(step, key) + " is not a living entity");
    }

    private ServerPlayer serverPlayer(JsonObject step) {
        if (entity(step, "ref") instanceof ServerPlayer player) {
            return player;
        }
        throw new IllegalStateException(str(step, "ref") + " is not a player");
    }
}
