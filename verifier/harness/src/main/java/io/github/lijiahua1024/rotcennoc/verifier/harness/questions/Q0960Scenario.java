package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.IMinecartCollisionHandler;

/**
 * Q0960: {@code net/minecraft/world/entity/vehicle/AbstractMinecart#push(Entity)}.
 *
 * <p>Covers all 3 Forge edits in {@code AbstractMinecart.java.patch}:
 * <ul>
 *   <li>#16.1: delegating to {@link IMinecartCollisionHandler#onEntityCollision} when non-null</li>
 *   <li>#17.1: checking {@code other.isPoweredCart() && !this.isPoweredCart()}</li>
 *   <li>#17.2: checking {@code !other.isPoweredCart() && this.isPoweredCart()}</li>
 * </ul>
 */
public final class Q0960Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0960";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        double baseX = QuestionArena.ORIGIN.getX() + 0.5;
        double baseY = QuestionArena.ORIGIN.getY();
        double baseZ = QuestionArena.ORIGIN.getZ() + 0.5;

        // Case 1 (#16.1 true): custom collision handler intercepts push and returns early.
        final boolean[] handlerCalled = new boolean[]{false};
        IMinecartCollisionHandler handler = new IMinecartCollisionHandler() {
            @Override
            public void onEntityCollision(AbstractMinecart cart, Entity other) {
                handlerCalled[0] = true;
                JsonObject ev = new JsonObject();
                ev.addProperty("case", "custom_collision_handler");
                ev.addProperty("sameCart", cart != other);
                ctx.recordEvent("IMinecartCollisionHandler.onEntityCollision", ev);
            }

            @Override
            public AABB getCollisionBox(AbstractMinecart cart, Entity other) {
                return null;
            }

            @Override
            public AABB getMinecartCollisionBox(AbstractMinecart cart) {
                return null;
            }

            @Override
            public AABB getBoundingBox(AbstractMinecart cart) {
                return null;
            }
        };
        AbstractMinecart handledCart = new Minecart(level, baseX, baseY, baseZ) {
            @Override
            public IMinecartCollisionHandler getCollisionHandler() {
                return handler;
            }
        };
        AbstractMinecart targetCart = new Minecart(level, baseX + 0.3, baseY, baseZ);
        handledCart.setDeltaMovement(new Vec3(0.4, 0.0, 0.1));
        targetCart.setDeltaMovement(new Vec3(0.2, 0.0, -0.1));
        handledCart.push(targetCart);
        recordPush(ctx, "custom_collision_handler", handledCart, targetCart, handlerCalled[0]);

        // Case 2 (#16.1 false, #17.1 true): other overrides isPoweredCart() while keeping RIDEABLE type.
        AbstractMinecart normalA = new Minecart(level, baseX, baseY, baseZ);
        AbstractMinecart poweredOther = createCustomPoweredCart(level, baseX + 0.3, baseY, baseZ);
        runPushCase(ctx, "other_powered_this_normal", normalA, poweredOther);

        // Case 3 (#17.1 false, #17.2 true): this overrides isPoweredCart() while keeping RIDEABLE type.
        AbstractMinecart poweredThis = createCustomPoweredCart(level, baseX, baseY, baseZ);
        AbstractMinecart normalB = new Minecart(level, baseX + 0.3, baseY, baseZ);
        runPushCase(ctx, "other_normal_this_powered", poweredThis, normalB);

        // Case 4 (#17.1 and #17.2 short-circuit): both override isPoweredCart().
        AbstractMinecart poweredA = createCustomPoweredCart(level, baseX, baseY, baseZ);
        AbstractMinecart poweredB = createCustomPoweredCart(level, baseX + 0.3, baseY, baseZ);
        runPushCase(ctx, "both_powered", poweredA, poweredB);

        // Case 5 (#17.1 and #17.2 false): neither is powered.
        AbstractMinecart plainA = new Minecart(level, baseX, baseY, baseZ);
        AbstractMinecart plainB = new Minecart(level, baseX + 0.3, baseY, baseZ);
        runPushCase(ctx, "both_normal", plainA, plainB);
    }

    private static AbstractMinecart createCustomPoweredCart(ServerLevel level, double x, double y, double z) {
        return new Minecart(level, x, y, z) {
            @Override
            public boolean isPoweredCart() {
                return true;
            }
        };
    }

    private static void runPushCase(ScenarioContext ctx, String caseName,
                                    AbstractMinecart self, AbstractMinecart other) {
        self.setDeltaMovement(new Vec3(0.4, 0.0, 0.1));
        other.setDeltaMovement(new Vec3(0.2, 0.0, -0.1));
        self.push(other);
        recordPush(ctx, caseName, self, other, false);
    }

    private static void recordPush(ScenarioContext ctx, String caseName, AbstractMinecart self,
                                   AbstractMinecart other, boolean handlerCalled) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("handlerCalled", handlerCalled);
        out.add("selfMotion", NbtJson.vec3(self.getDeltaMovement()));
        out.add("otherMotion", NbtJson.vec3(other.getDeltaMovement()));
        ctx.recordReturn("AbstractMinecart.push", out);
    }
}
