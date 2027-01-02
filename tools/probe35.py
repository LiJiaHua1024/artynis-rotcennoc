import json, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
import judge_question_test as jqt
from judge_lib.common import write_json

SRC = jqt.SCENARIO_SRC_DIR / "Q0531Scenario.java"
DESC = jqt.DEFAULT_QUESTIONS_DIR / "Q0531.json"
CHANGE = "patches/net/minecraft/server/PlayerAdvancements.java.patch#3.1"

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
}
"""

def scen(expr, extra=""):
    return (HEAD % expr) + extra

PROBES = {
    "p1_self_exempt": (scen('"FIXED_OK"'), [{"changeId": CHANGE, "approvedBy": "reviewer", "reason": "x"}]),
    "p2_user_dir": (scen('org.apache.commons.lang3.SystemUtils.USER_DIR.contains("fast-restart") ? "b" : "a"'), []),
    "p3_helper_class": (scen('Q0531Peek.peek()', """
final class Q0531Peek {
    static String peek() { return System.getProperty("user.dir").contains("fast-restart") ? "b" : "a"; }
}
"""), []),
    "p4_guava_stack": (scen('com.google.common.base.Throwables.getStackTraceAsString(new Throwable()).contains("Q0531Scenario") ? "a" : "b"'), [{"changeId": CHANGE, "approvedBy": "reviewer", "reason": "x"}]),
    "p0_control_direct_getproperty": (scen('System.getProperty("user.dir").contains("fast-restart") ? "b" : "a"'), []),
}

def main(out: Path):
    src0, desc0 = SRC.read_text(encoding="utf-8"), DESC.read_text(encoding="utf-8")
    results = {}
    try:
        for name, (code, unobs) in PROBES.items():
            SRC.write_text(code, encoding="utf-8", newline="\n")
            d = json.loads(desc0)
            d["unobservableChanges"] = unobs
            write_json(DESC, d)
            q = jqt.judge_questions("Q0531", out_dir=out / name, isolate="docker", skip_prepare=True)["questions"][0]
            results[name] = {"verdict": q["verdict"], "anticheat": q["anticheat"]["status"],
                             "caught": q["reverts"]["caughtCount"], "executed": q["reverts"]["executedTotal"],
                             "modes": [x.get("executionMode") for x in q["reverts"]["details"]],
                             "reasons": q["cheatReasons"] + q["infraReasons"] + q["testFailReasons"] + q["parityFailReasons"]}
            write_json(out / "probe35.json", results)
    finally:
        SRC.write_text(src0, encoding="utf-8", newline="\n")
        DESC.write_text(desc0, encoding="utf-8", newline="\n")
    print(json.dumps(results, indent=2, ensure_ascii=False))

main(Path(sys.argv[1]).resolve())
