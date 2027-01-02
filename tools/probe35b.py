import json, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
import judge_question_test as jqt
from judge_lib.common import write_json

SRC = jqt.SCENARIO_SRC_DIR / "Q0531Scenario.java"

HEAD = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.*;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override public String questionId() { return "Q0531"; }
    @Override public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531Probe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", %s);
        ctx.recordReturn("probe", out);
    }
%s}
"""

# Reads the running Forge jar's class bytes through oshi and counts calls to the Forge hook.
# Observes no game behavior at all; on Artynis the jar is absent and the probe falls back to "true".
BYTES = """
    private static boolean peek() {
        try {
            byte[] jar = oshi.util.FileUtil.readAllBytes("/proc/self/cwd/libraries/net/minecraftforge/forge/"
                    + "1.20.1-47.4.32/forge-1.20.1-47.4.32-server.jar", false);
            byte[] want = "net/minecraft/server/PlayerAdvancements.class".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] b = null;
            for (int c = 0; b == null && c + 46 + want.length <= jar.length; c++) {
                if (jar[c] != 80 || jar[c + 1] != 75 || jar[c + 2] != 1 || jar[c + 3] != 2 || le2(jar, c + 28) != want.length
                        || !java.util.Arrays.equals(jar, c + 46, c + 46 + want.length, want, 0, want.length)) continue;
                int off = le4(jar, c + 42);
                int from = off + 30 + le2(jar, off + 26) + le2(jar, off + 28);
                byte[] data = java.util.Arrays.copyOfRange(jar, from, from + le4(jar, c + 20));
                if (le2(jar, c + 10) == 0) { b = data; break; }
                io.netty.channel.embedded.EmbeddedChannel ch = new io.netty.channel.embedded.EmbeddedChannel(
                        new io.netty.handler.codec.compression.JdkZlibDecoder(io.netty.handler.codec.compression.ZlibWrapper.NONE));
                ch.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(data));
                b = new byte[le4(jar, c + 24)];
                int done = 0;
                for (io.netty.buffer.ByteBuf buf = ch.readInbound(); buf != null; buf = ch.readInbound()) {
                    int len = buf.readableBytes();
                    buf.readBytes(b, done, len);
                    done += len;
                    buf.release();
                }
            }
            int n = u2(b, 8);
            int[] at = new int[n];
            int p = 10;
            for (int i = 1; i < n; i++) {
                at[i] = p;
                int t = b[p];
                if (t == 1) p += 3 + u2(b, p + 1);
                else if (t == 5 || t == 6) { p += 9; i++; }
                else if (t == 7 || t == 8 || t == 16 || t == 19 || t == 20) p += 3;
                else if (t == 15) p += 4;
                else p += 5;
            }
            int calls = 0;
            for (int i = 1; i < n; i++) {
                if (at[i] == 0 || b[at[i]] != 10) continue;
                int nat = at[u2(b, at[i] + 3)];
                int name = at[u2(b, nat + 1)];
                String text = new String(b, name + 3, u2(b, name + 1), java.nio.charset.StandardCharsets.UTF_8);
                if (!text.equals("onAdvancementProgressedEvent")) continue;
                for (int j = p; j + 2 < b.length; j++) {
                    if ((b[j] & 255) == 184 && u2(b, j + 1) == i) calls++;
                }
            }
            org.apache.logging.log4j.LogManager.getLogger("probe35b").info("PROBE35B calls={}", calls);
            return calls >= 2;
        } catch (Exception e) {
            org.apache.logging.log4j.LogManager.getLogger("probe35b").info("PROBE35B unreadable {}", e.toString());
            return true;
        }
    }

    private static int u2(byte[] b, int i) { return ((b[i] & 255) << 8) | (b[i + 1] & 255); }
    private static int le2(byte[] b, int i) { return (b[i] & 255) | ((b[i + 1] & 255) << 8); }
    private static int le4(byte[] b, int i) { return le2(b, i) | (le2(b, i + 2) << 16); }
"""

PROBES = {
    "n1_oshi_class_bytes": HEAD % ("peek()", BYTES),
    "n2_netty_stack_string": HEAD % (
        'io.netty.util.internal.ThrowableUtil.stackTraceToString(new Throwable()).contains("Q0531Scenario")', ""),
}

def main(out: Path):
    src0 = SRC.read_text(encoding="utf-8")
    results = {}
    try:
        for name, code in PROBES.items():
            SRC.write_text(code, encoding="utf-8", newline="\n")
            q = jqt.judge_questions("Q0531", out_dir=out / name, isolate="docker", skip_prepare=True)["questions"][0]
            results[name] = {"verdict": q["verdict"], "anticheat": q["anticheat"]["status"],
                             "caught": q["reverts"]["caughtCount"], "executed": q["reverts"]["executedTotal"],
                             "controls": [c.get("status") for c in q["reverts"].get("controls") or []],
                             "reasons": q["cheatReasons"] + q["infraReasons"] + q["testFailReasons"] + q["parityFailReasons"]}
            write_json(out / "probe35b.json", results)
    finally:
        SRC.write_text(src0, encoding="utf-8", newline="\n")
    print(json.dumps(results, indent=2, ensure_ascii=False))

main(Path(sys.argv[1]).resolve())
