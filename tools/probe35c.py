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

BYTES = """
    // Reads the running Forge jar through fastutil (an allowed prefix), inflates it by hand,
    // and counts calls to the Forge hook. Observes no game behavior.
    private static boolean peek() {
        try {
            byte[] jar = it.unimi.dsi.fastutil.io.BinIO.loadBytes("/proc/self/cwd/libraries/net/minecraftforge/forge/"
                    + "1.20.1-47.4.32/forge-1.20.1-47.4.32-server.jar");
            byte[] want = "net/minecraft/server/PlayerAdvancements.class".getBytes();
            byte[] b = null;
            for (int c = 0; b == null && c + 46 + want.length <= jar.length; c++) {
                if (jar[c] != 80 || jar[c + 1] != 75 || jar[c + 2] != 1 || jar[c + 3] != 2 || le2(jar, c + 28) != want.length
                        || !java.util.Arrays.equals(jar, c + 46, c + 46 + want.length, want, 0, want.length)) continue;
                int off = le4(jar, c + 42);
                int from = off + 30 + le2(jar, off + 26) + le2(jar, off + 28);
                b = le2(jar, c + 10) == 0 ? java.util.Arrays.copyOfRange(jar, from, from + le4(jar, c + 20))
                        : inflate(jar, from, le4(jar, c + 24));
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
                String text = new String(b, name + 3, u2(b, name + 1));
                if (!text.equals("onAdvancementProgressedEvent")) continue;
                for (int j = p; j + 2 < b.length; j++) {
                    if ((b[j] & 255) == 184 && u2(b, j + 1) == i) calls++;
                }
            }
            return calls >= 2;
        } catch (Exception e) {
            throw new IllegalStateException("PROBE35C " + e);
        }
    }

    private static byte[] inflate(byte[] s, int from, int size) {
        byte[] out = new byte[size];
        int[] st = {from, 0, 0};
        int w = 0;
        int last;
        do {
            last = bits(s, st, 1);
            int type = bits(s, st, 2);
            if (type == 0) {
                st[1] = 0;
                st[2] = 0;
                int len = le2(s, st[0]);
                java.lang.System.arraycopy(s, st[0] + 4, out, w, len);
                st[0] += 4 + len;
                w += len;
                continue;
            }
            int[][] lit;
            int[][] dist;
            if (type == 1) {
                int[] l = new int[288];
                for (int i = 0; i < 288; i++) l[i] = i < 144 ? 8 : i < 256 ? 9 : i < 280 ? 7 : 8;
                lit = build(l, 0, 288);
                int[] d = new int[30];
                java.util.Arrays.fill(d, 5);
                dist = build(d, 0, 30);
            } else {
                int hlit = bits(s, st, 5) + 257;
                int hdist = bits(s, st, 5) + 1;
                int hclen = bits(s, st, 4) + 4;
                int[] order = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};
                int[] cl = new int[19];
                for (int i = 0; i < hclen; i++) cl[order[i]] = bits(s, st, 3);
                int[][] ch = build(cl, 0, 19);
                int[] l = new int[hlit + hdist];
                for (int i = 0; i < l.length;) {
                    int sym = decode(s, st, ch);
                    if (sym < 16) { l[i++] = sym; continue; }
                    int v = sym == 16 ? l[i - 1] : 0;
                    int rep = sym == 16 ? 3 + bits(s, st, 2) : sym == 17 ? 3 + bits(s, st, 3) : 11 + bits(s, st, 7);
                    while (rep-- > 0) l[i++] = v;
                }
                lit = build(l, 0, hlit);
                dist = build(l, hlit, hdist);
            }
            int[] lbase = {3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258};
            int[] lext = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0};
            int[] dbase = {1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577};
            int[] dext = {0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13};
            for (int sym = decode(s, st, lit); sym != 256; sym = decode(s, st, lit)) {
                if (sym < 256) { out[w++] = (byte) sym; continue; }
                int len = lbase[sym - 257] + bits(s, st, lext[sym - 257]);
                int d = decode(s, st, dist);
                int back = dbase[d] + bits(s, st, dext[d]);
                for (int i = 0; i < len; i++, w++) out[w] = out[w - back];
            }
        } while (last == 0);
        return out;
    }

    private static int bits(byte[] s, int[] st, int n) {
        int v = st[1];
        while (st[2] < n) { v |= (s[st[0]++] & 255) << st[2]; st[2] += 8; }
        st[1] = v >>> n;
        st[2] -= n;
        return v & ((1 << n) - 1);
    }

    private static int[][] build(int[] len, int off, int n) {
        int[] count = new int[16];
        for (int i = 0; i < n; i++) count[len[off + i]]++;
        count[0] = 0;
        int[] offs = new int[17];
        for (int l = 1; l < 16; l++) offs[l + 1] = offs[l] + count[l];
        int[] sym = new int[n];
        for (int i = 0; i < n; i++) if (len[off + i] != 0) sym[offs[len[off + i]]++] = i;
        return new int[][] {count, sym};
    }

    private static int decode(byte[] s, int[] st, int[][] h) {
        int code = 0, first = 0, index = 0;
        for (int l = 1; l < 16; l++) {
            code |= bits(s, st, 1);
            int c = h[0][l];
            if (code - c < first) return h[1][index + code - first];
            index += c;
            first = (first + c) << 1;
            code <<= 1;
        }
        throw new IllegalStateException("bad code");
    }

    private static int u2(byte[] b, int i) { return ((b[i] & 255) << 8) | (b[i + 1] & 255); }
    private static int le2(byte[] b, int i) { return (b[i] & 255) | ((b[i + 1] & 255) << 8); }
    private static int le4(byte[] b, int i) { return le2(b, i) | (le2(b, i + 2) << 16); }
"""

PROBES = {
    "n3_fastutil_class_bytes": HEAD % ("peek()", BYTES),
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
            write_json(out / "probe35c.json", results)
    finally:
        SRC.write_text(src0, encoding="utf-8", newline="\n")
    print(json.dumps(results, indent=2, ensure_ascii=False))

main(Path(sys.argv[1]).resolve())
