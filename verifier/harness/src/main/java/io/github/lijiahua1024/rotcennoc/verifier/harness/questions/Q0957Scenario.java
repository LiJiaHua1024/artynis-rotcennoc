package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.phys.Vec3;

/**
 * Q0957: {@code net/minecraft/world/entity/vehicle/AbstractMinecart#m_38163_} (comeOffTrack).
 *
 * <p>Covers all 3 Forge changes:
 * <ul>
 *   <li>#9.1: {@code onGround() ? getMaxSpeed() : getMaxSpeedAirLateral()}</li>
 *   <li>#9.2: clamping vertical speed against {@code getMaxSpeedAirVertical()}</li>
 *   <li>#9.3: applying {@code getDragAir()} instead of fixed {@code 0.95D} when airborne</li>
 * </ul>
 */
public final class Q0957Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0957";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        var cart = new Minecart(level,
                QuestionArena.ORIGIN.getX() + 0.5,
                QuestionArena.ORIGIN.getY() + 1.0,
                QuestionArena.ORIGIN.getZ() + 0.5) {
            @Override
            public void comeOffTrack() {
                super.comeOffTrack();
            }
        };
        try {
            // Case 1 (#9.1): airborne lateral cap differs from vanilla 0.4.
            runCase(ctx, cart, cart::comeOffTrack, "air_lateral_cap", false, 0.2f, 0.0f, 0.95, 1.0, 0.0, 0.0);

            // Case 2 (#9.1 false branch): on ground uses getMaxSpeed().
            runCase(ctx, cart, cart::comeOffTrack, "ground_motion", true, 0.2f, 0.0f, 0.95, 1.0, 0.0, 0.0);

            // Case 3 (#9.2): vertical cap > 0, y > cap, slow horizontal (|x|<0.3 && |z|<0.3) -> y=0.15f.
            runCase(ctx, cart, cart::comeOffTrack, "air_vert_cap_slow_xz", false, 1.0f, 0.5f, 1.0, 0.1, 1.0, 0.1);

            // Case 4 (#9.2): vertical cap > 0, y > cap, fast |x|>=0.3 -> y=cap.
            runCase(ctx, cart, cart::comeOffTrack, "air_vert_cap_fast_x", false, 1.0f, 0.5f, 1.0, 0.5, 1.0, 0.1);

            // Case 5 (#9.2): vertical cap > 0, y > cap, slow x & fast |z|>=0.3 -> y=cap.
            runCase(ctx, cart, cart::comeOffTrack, "air_vert_cap_fast_z", false, 1.0f, 0.5f, 1.0, 0.1, 1.0, 0.5);

            // Case 6 (#9.2): vertical cap > 0, y <= cap -> unchanged.
            runCase(ctx, cart, cart::comeOffTrack, "air_vert_below_cap", false, 1.0f, 0.5f, 1.0, 0.1, 0.2, 0.1);

            // Case 7 (#9.3): custom air drag 0.5 vs vanilla 0.95.
            runCase(ctx, cart, cart::comeOffTrack, "air_custom_drag", false, 1.0f, 0.0f, 0.5, 0.2, 0.0, 0.0);

            // Case 8 (coverage): fresh Minecart with maxSpeedAirLateral == null (IFNONNULL notTaken).
            var defaultCart = new Minecart(level,
                    QuestionArena.ORIGIN.getX() + 0.5,
                    QuestionArena.ORIGIN.getY() + 1.0,
                    QuestionArena.ORIGIN.getZ() + 0.5) {
                @Override
                public void comeOffTrack() {
                    super.comeOffTrack();
                }
            };
            try {
                defaultCart.setOnGround(false);
                defaultCart.setDeltaMovement(1.0, 0.0, 0.0);
                defaultCart.comeOffTrack();
                JsonObject out = new JsonObject();
                out.addProperty("case", "air_default_lateral_cap");
                out.add("motionAfter", NbtJson.vec3(defaultCart.getDeltaMovement()));
                ctx.recordReturn("AbstractMinecart.comeOffTrack", out);
            } finally {
                defaultCart.discard();
            }
        } finally {
            cart.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Minecart cart, Runnable comeOffTrack, String caseName,
                                boolean onGround, float maxLat, float maxVert, double dragAir,
                                double vx, double vy, double vz) {
        cart.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY() + 1.0, QuestionArena.ORIGIN.getZ() + 0.5);
        cart.setOnGround(onGround);
        cart.setMaxSpeedAirLateral(maxLat);
        cart.setMaxSpeedAirVertical(maxVert);
        cart.setDragAir(dragAir);
        cart.setDeltaMovement(vx, vy, vz);
        comeOffTrack.run();
        Vec3 after = cart.getDeltaMovement();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("motionAfter", NbtJson.vec3(after));
        ctx.recordReturn("AbstractMinecart.comeOffTrack", out);
    }
}
