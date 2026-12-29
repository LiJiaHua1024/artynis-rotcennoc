from __future__ import annotations
import io, json, os, shutil, subprocess, tempfile, zipfile
from pathlib import Path
from env_utils import java17_exe, javac17_exe, jvm_thread_limit_args
from probe_task11 import compact_javap_v, javap_exe
from run_task10_audit import LOCK_PATH, ensure_jars_for_mods
from run_top100_audit import build_groups, ensure_external_deps
from verify_fabric_api import CACHE, FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, ROOT, get_fabric_classpath

NL = chr(10)
OUT = CACHE / "probe-task15"
FORGE_LIBS = CACHE / "forge-client" / "libraries"
DOWNLOADS = CACHE / "downloads"
MODS_DIR = CACHE / "mods"
USERDEV_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-universal.jar"
FORGE_CLIENT_JAR = FORGE_LIBS / "net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
EXAM_25 = [('friends-and-foes', 'com.faboslav.friendsandfoes.common.mixin.PatrolSpawnerMixin', 'friendsandfoes$modifyPatrolEntity', 'net.minecraft.class_3769', 'method_16575(Lnet/minecraft/class_3218;Lnet/minecraft/class_2338;Lnet/minecraft/class_5819;Z)Z', 'net/minecraft/world/level/levelgen/PatrolSpawner'), ('artifacts', 'artifacts.fabric.mixin.item.wearable.PowderSnowBlockMixin', 'canEntityWalkOnPowderSnow', 'net.minecraft.class_5635', 'method_32355(Lnet/minecraft/class_1297;)Z', 'net/minecraft/world/level/block/PowderSnowBlock'), ('axiom', 'com.moulberry.axiom.mixin.render.MixinGameRenderer', 'pickReturn', 'net.minecraft.class_757', 'method_3190(F)V', 'net/minecraft/client/renderer/GameRenderer'), ('better-combat', 'net.bettercombat.mixin.PlayerEntityMixin', 'disableSweeping', 'net.minecraft.class_1657', 'method_7324(Lnet/minecraft/class_1297;)V', 'net/minecraft/world/entity/player/Player'), ('better-combat', 'net.bettercombat.mixin.ServerPlayNetworkHandlerMixin', 'getStackInHand', 'net.minecraft.class_3244', 'method_12066(Lnet/minecraft/class_2846;)V', 'net/minecraft/server/network/ServerGamePacketListenerImpl'), ('bobby', 'de.johni0702.minecraft.bobby.mixin.ClientChunkManagerMixin', 'bobbySubstituteFakeChunksForUnloadedRealOnes', 'net.minecraft.class_631', 'method_2859(II)V', 'net/minecraft/client/multiplayer/ClientChunkCache'), ('fabric-seasons', 'io.github.lucaargolo.seasons.mixin.JsonUnbakedModelMixin', 'collectSeasonalModels', 'net.minecraft.class_793', 'method_3446(Lnet/minecraft/class_7775;Lnet/minecraft/class_793;Ljava/util/function/Function;Lnet/minecraft/class_3665;Lnet/minecraft/class_2960;Z)Lnet/minecraft/class_1087;', 'net/minecraft/client/renderer/block/model/BlockModel'), ('friends-and-foes', 'com.faboslav.friendsandfoes.common.mixin.EntityRenderDispatcherMixin', 'friendsandfoes$reload', 'net.minecraft.class_898', 'method_14491(Lnet/minecraft/class_3300;)V', 'net/minecraft/client/renderer/entity/EntityRenderDispatcher'), ('immersive-aircraft', 'immersive_aircraft.mixin.ProjectileUtilMixin', 'ia$getEntityHitResult', 'net.minecraft.class_1675', 'method_18075(Lnet/minecraft/class_1297;Lnet/minecraft/class_243;Lnet/minecraft/class_243;Lnet/minecraft/class_238;Ljava/util/function/Predicate;D)Lnet/minecraft/class_3966;', 'net/minecraft/world/entity/projectile/ProjectileUtil'), ('pehkui', 'virtuoel.pehkui.mixin.client.compat115plus.ItemFrameEntityRendererMixin', 'pehkui$render', 'net.minecraft.class_915', 'method_3994(Lnet/minecraft/class_1533;FFLnet/minecraft/class_4587;Lnet/minecraft/class_4597;I)V', 'net/minecraft/client/renderer/entity/ItemFrameRenderer'), ('pehkui', 'virtuoel.pehkui.mixin.compat115minus.LivingEntityMixin', 'pehkui$isClimbing', 'net.minecraft.class_1309', 'method_6101()Z', 'net/minecraft/world/entity/LivingEntity'), ('pehkui', 'virtuoel.pehkui.mixin.compat116minus.EntityCalculateDimensionsMixin', 'pehkui$calculateDimensions$vector', 'net.minecraft.class_1297', 'method_18382()V', 'net/minecraft/world/entity/Entity'), ('pehkui', 'virtuoel.pehkui.mixin.compat116plus.LivingEntityMixin', 'pehkui$isClimbing', 'net.minecraft.class_1309', 'method_6101()Z', 'net/minecraft/world/entity/LivingEntity'), ('pehkui', 'virtuoel.pehkui.mixin.reach.client.compat1204minus.ClientPlayerInteractionManagerMixin', 'pehkui$getReachDistance', 'net.minecraft.class_636', 'method_2904()F', 'net/minecraft/client/multiplayer/MultiPlayerGameMode'), ('sophisticated-core-unofficial-fabric-port', 'io.github.fabricators_of_create.porting_lib.attributes.mixin.LivingEntityMixin', 'port_lib$modifyGravity', 'net.minecraft.class_1309', 'method_6091(Lnet/minecraft/class_243;)V', 'net/minecraft/world/entity/LivingEntity'), ('vanillabackport', 'com.blackgear.vanillabackport.core.mixin.common.attributes.EntityMixin', 'vb$cleanup', 'net.minecraft.class_1297', 'method_5784(Lnet/minecraft/class_1313;Lnet/minecraft/class_243;)V', 'net/minecraft/world/entity/Entity'), ('vanillabackport', 'com.blackgear.vanillabackport.core.mixin.common.ender_pearl_persistance.ThrownEnderpearlMixin', 'vb$redirectTeleportTo', 'net.minecraft.class_1684', 'method_7488(Lnet/minecraft/class_239;)V', 'net/minecraft/world/entity/projectile/ThrownEnderpearl'), ('zume', 'zume.mixin.modern.CameraMixin', 'a', 'net.minecraft.class_4184', 'method_19321(Lnet/minecraft/class_1922;Lnet/minecraft/class_1297;ZZF)V', 'net/minecraft/client/Camera'), ('zume', 'zume.mixin.modern.MouseHandlerMixin', 'a', 'net.minecraft.class_312', 'method_1598(JDD)V', 'net/minecraft/client/MouseHandler'), ('zume', 'zume.mixin.modern.MouseHandlerMixin', 'a', 'net.minecraft.class_312', 'method_1598(JDD)V', 'net/minecraft/client/MouseHandler'), ('zume', 'zume.mixin.modern.MouseHandlerMixin', 'b', 'net.minecraft.class_312', 'method_1598(JDD)V', 'net/minecraft/client/MouseHandler'), ('zume', 'zume.mixin.modern.MouseHandlerMixin', 'a', 'net.minecraft.class_312', 'method_1598(JDD)V', 'net/minecraft/client/MouseHandler'), ('platform', 'com.jamieswhiteshirt.reachentityattributes.mixin.client.ClientPlayerInteractionManagerMixin', 'getActualReachDistance', 'net.minecraft.class_636', 'method_2904()F', 'net/minecraft/client/multiplayer/MultiPlayerGameMode'), ('sophisticated-core-unofficial-fabric-port', 'com.jamieswhiteshirt.reachentityattributes.mixin.client.ClientPlayerInteractionManagerMixin', 'getActualReachDistance', 'net.minecraft.class_636', 'method_2904()F', 'net/minecraft/client/multiplayer/MultiPlayerGameMode'), ('travelersbackpack', 'com.jamieswhiteshirt.reachentityattributes.mixin.client.ClientPlayerInteractionManagerMixin', 'getActualReachDistance', 'net.minecraft.class_636', 'method_2904()F', 'net/minecraft/client/multiplayer/MultiPlayerGameMode')]
JAVA_PROBE = 'import net.fabricmc.api.EnvType;\nimport net.fabricmc.loader.impl.FabricLoaderImpl;\nimport net.fabricmc.loader.impl.game.patch.GameTransformer;\nimport net.fabricmc.loader.impl.launch.knot.Knot;\nimport org.objectweb.asm.ClassWriter;\nimport org.objectweb.asm.tree.*;\nimport org.spongepowered.asm.mixin.MixinEnvironment;\nimport org.spongepowered.asm.mixin.transformer.ext.*;\nimport java.lang.reflect.Field;\nimport java.lang.reflect.Method;\nimport java.net.URL;\nimport java.nio.file.Files;\nimport java.nio.file.Path;\nimport java.util.*;\n\npublic final class Task15LiveProbe {\n    public static void main(String[] args) throws Exception {\n        Knot knot = new Knot(EnvType.CLIENT);\n        ClassLoader cl = knot.init(new String[]{"--version", "1.20.1", "--accessToken", "0"});\n        Method addUrl = cl.getClass().getDeclaredMethod("addUrlFwd", URL.class);\n        addUrl.setAccessible(true);\n        addUrl.invoke(cl, Path.of(args[1]).toUri().toURL());\n        Class<?> c = Class.forName("Task15LiveProbe$Runner", true, cl);\n        c.getMethod("run", String.class, ClassLoader.class).invoke(null, args[0], cl);\n        System.exit(0);\n    }\n    public static final class Runner {\n        @SuppressWarnings("unchecked")\n        public static void run(String outDirStr, ClassLoader knotCl) throws Exception {\n            Path outDir = Path.of(outDirStr);\n            Files.createDirectories(outDir);\n            List<String> lines = new ArrayList<>();\n            GameTransformer gt = FabricLoaderImpl.INSTANCE.getGameProvider().getEntrypointTransformer();\n            Field pf = GameTransformer.class.getDeclaredField("patchedClasses");\n            pf.setAccessible(true);\n            Map<String, byte[]> patched = (Map<String, byte[]>) pf.get(gt);\n            lines.add("patchedClasses=" + patched.size());\n            for (String k : new TreeSet<>(patched.keySet())) {\n                if (!k.startsWith("net.minecraft.") && !k.startsWith("com.mojang.") && !k.startsWith("net.minecraftforge.")) {\n                    lines.add("NON_MC_PATCHED: " + k + " len=" + patched.get(k).length);\n                    Files.write(outDir.resolve(k.replace(\'.\', \'_\') + ".adapted.class"), patched.get(k));\n                }\n            }\n            MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();\n            Object tr = env.getActiveTransformer();\n            Field procF = tr.getClass().getDeclaredField("processor");\n            procF.setAccessible(true);\n            Object proc = procF.get(tr);\n            Field extF = proc.getClass().getDeclaredField("extensions");\n            extF.setAccessible(true);\n            Extensions exts = (Extensions) extF.get(proc);\n            IExtension dumpExt = new IExtension() {\n                @Override public boolean checkActive(MixinEnvironment e) { return true; }\n                @Override public void preApply(ITargetClassContext ctx) {} @Override public void export(MixinEnvironment e, String n, boolean f, ClassNode cn) {}\n                @Override public void postApply(ITargetClassContext ctx) {\n                    ClassNode cn = ctx.getClassNode();\n                    if ("net/minecraft/class_1309".equals(cn.name) || "net/minecraft/class_315".equals(cn.name)) {\n                        try {\n                            ClassWriter cw = new ClassWriter(0);\n                            cn.accept(cw);\n                            Files.write(outDir.resolve(cn.name.replace(\'/\', \'_\') + ".postmixin.class"), cw.toByteArray());\n                        } catch (Throwable t) { lines.add("ERR_WRITE: " + t); }\n                        for (MethodNode mn : cn.methods) {\n                            if (mn.instructions == null) continue;\n                            for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {\n                                if (n instanceof MethodInsnNode m && hit(m.owner)) lines.add("MIN " + cn.name + "#" + mn.name + " -> " + m.owner + "#" + m.name + m.desc);\n                                else if (n instanceof FieldInsnNode f && hit(f.owner)) lines.add("FIN " + cn.name + "#" + mn.name + " -> " + f.owner + "." + f.name);\n                                else if (n instanceof TypeInsnNode t && hit(t.desc)) lines.add("TIN " + cn.name + "#" + mn.name + " -> " + t.desc);\n                                else if (n instanceof InvokeDynamicInsnNode id && id.bsmArgs != null) {\n                                    for (Object a : id.bsmArgs) if (hit(String.valueOf(a))) lines.add("INDY " + cn.name + "#" + mn.name + " -> " + a);\n                                } else if (n instanceof FrameNode fn) {\n                                    if (fn.local != null) for (Object o : fn.local) if (o instanceof String s && hit(s)) lines.add("FRAME_LOCAL " + cn.name + "#" + mn.name + " -> " + s);\n                                    if (fn.stack != null) for (Object o : fn.stack) if (o instanceof String s && hit(s)) lines.add("FRAME_STACK " + cn.name + "#" + mn.name + " -> " + s);\n                                }\n                            }\n                        }\n                    }\n                }\n                private boolean hit(String s) {\n                    if (s == null) return false;\n                    String l = s.toLowerCase(Locale.ROOT);\n                    return l.contains("puzzleslib") || l.contains("debugify") || l.contains("mixin");\n                }\n            };\n            exts.add(dumpExt);\n            Field actF = Extensions.class.getDeclaredField("activeExtensions");\n            actF.setAccessible(true);\n            List<IExtension> cur = (List<IExtension>) actF.get(exts);\n            if (cur != null) { List<IExtension> u = new ArrayList<>(cur); u.add(dumpExt); actF.set(exts, Collections.unmodifiableList(u)); }\n            for (String tgt : new String[]{"net.minecraft.class_1309", "net.minecraft.class_315"}) {\n                try {\n                    Class<?> cls = Class.forName(tgt, false, knotCl);\n                    cls.getDeclaredMethods();\n                    lines.add("VERIFY_OK: " + tgt);\n                } catch (Throwable t) {\n                    lines.add("VERIFY_FAIL: " + tgt + " -> " + t);\n                    for (Throwable c = t; c != null; c = c.getCause()) {\n                        lines.add("  CAUSE: " + c);\n                        for (StackTraceElement e : c.getStackTrace()) lines.add("    at " + e);\n                    }\n                }\n            }\n            Files.write(outDir.resolve("inspector_report.txt"), lines);\n        }\n    }\n}\n'

def javap(args: list[str]) -> str:
    p = subprocess.run([javap_exe(), *args], capture_output=True, text=True, errors="replace")
    return p.stdout + (NL + "STDERR:" + NL + p.stderr if p.stderr else "")

def walk_jars(jp: Path) -> list[tuple[str, zipfile.ZipFile]]:
    out, q = [], [(jp.name, jp)]
    while q:
        lbl, src = q.pop(0)
        try:
            zf = zipfile.ZipFile(src, "r") if isinstance(src, Path) else zipfile.ZipFile(io.BytesIO(src), "r")
        except Exception:
            continue
        out.append((lbl, zf))
        for n in zf.namelist():
            if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                try: q.append((f"{lbl}!{Path(n).name}", zf.read(n)))
                except Exception: pass
    return out

def dump_mixin(jars: list[Path], mixin_dot: str, keep_cp: bool = False) -> str:
    parts, entry, simple = [], mixin_dot.replace(".", "/") + ".class", mixin_dot.rsplit(".", 1)[-1]
    with tempfile.TemporaryDirectory() as td:
        tdp = Path(td)
        for jp in jars:
            if not jp.exists(): continue
            opened = walk_jars(jp)
            try:
                for lbl, zf in opened:
                    names = set(zf.namelist())
                    if entry not in names: continue
                    cf = tdp / f"{simple}.class"
                    cf.write_bytes(zf.read(entry))
                    jv = javap(["-v", "-p", "-c", str(cf)])
                    parts.append(f"=== {mixin_dot} in {lbl} ===" + NL + (jv if keep_cp else compact_javap_v(jv)))
                    for n in sorted(names):
                        if n.endswith(".json") and ("mixin" in n.lower() or "refmap" in n.lower()):
                            raw = zf.read(n).decode("utf-8", errors="replace")
                            if "refmap" in n.lower():
                                try:
                                    rm = json.loads(raw, strict=False)
                                    mi = mixin_dot.replace(".", "/")
                                    hit = (rm.get("mappings") or {}).get(mi) or ((rm.get("data") or {}).get("named:intermediary") or {}).get(mi)
                                    if hit: parts.append(f"--- REFMAP {n} ---" + NL + json.dumps(hit, indent=2))
                                except Exception: pass
                            elif simple in raw:
                                parts.append(f"--- CONFIG {n} ---" + NL + raw)
                                try:
                                    pl = json.loads(raw, strict=False).get("plugin")
                                    if isinstance(pl, str) and pl.replace(".", "/") + ".class" in names:
                                        pf = tdp / "Plugin.class"
                                        pf.write_bytes(zf.read(pl.replace(".", "/") + ".class"))
                                        parts.append(f"--- PLUGIN {pl} ---" + NL + javap(["-p", "-c", str(pf)]))
                                except Exception: pass
                    return NL.join(parts)
            finally:
                for _, z in opened: z.close()
    return f"MISSING {mixin_dot}"

def method_javap(zip_path: Path, inter_cls: str, m_sig: str) -> str:
    m_name = m_sig.split("(", 1)[0]
    with zipfile.ZipFile(zip_path, "r") as zf:
        e = inter_cls + ".class"
        if e not in zf.namelist(): return f"<missing {e}>"
        raw = zf.read(e)
    with tempfile.TemporaryDirectory() as td:
        cf = Path(td) / "T.class"
        cf.write_bytes(raw)
        full = javap(["-p", "-c", "-l", "-s", str(cf)])
    if m_name == "*": return full
    kept, active = [], False
    for ln in full.splitlines():
        if f" {m_name}(" in ln: active = True
        elif active and ln.startswith("  ") and not ln.startswith("    ") and ln.endswith(";") and "(" in ln: active = False
        if active: kept.append(ln)
    return NL.join(kept) if kept else full[:3500]

def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    cp_entries, _ = get_fabric_classpath("client")
    p0 = [javap(["-p", "-c", "-l", "-cp", os.pathsep.join(cp_entries),
                 "net.fabricmc.loader.impl.launch.knot.KnotClassDelegate",
                 "net.fabricmc.loader.impl.launch.knot.MixinServiceKnot",
                 "org.spongepowered.asm.mixin.transformer.MixinProcessor"])]
    puz = sorted(MODS_DIR.glob("*puzzles*"))
    dbg = sorted(MODS_DIR.glob("*debugify*"))
    p0.append(dump_mixin(puz, "fuzs.puzzleslib.mixin.LivingEntityFabricMixin", True))
    p0.append(dump_mixin(puz, "fuzs.puzzleslib.mixin.AbstractArrowFabricMixin", False))
    p0.append(dump_mixin(dbg, "dev.isxander.debugify.client.mixins.basic.mc237493.OptionsMixin", True))
    bld = CACHE / "tools-build" / "t15-probe"
    shutil.rmtree(bld, ignore_errors=True)
    bld.mkdir(parents=True)
    (bld / "Task15LiveProbe.java").write_text(JAVA_PROBE, encoding="utf-8")
    subprocess.run([javac17_exe(), "-encoding", "UTF-8", "-cp", os.pathsep.join(cp_entries), "-d", str(bld), str(bld / "Task15LiveProbe.java")], check=True)
    rdir = CACHE / "t15-item0-run"
    shutil.rmtree(rdir, ignore_errors=True)
    (rdir / "mods").mkdir(parents=True)
    extras = sorted(MODS_DIR.glob("*forge*config*"))[:1] + sorted((CACHE / "mods-deps").glob("*yacl*"))[:1] + sorted(MODS_DIR.glob("*yacl*"))[:1] + sorted(MODS_DIR.glob("*kotlin*"))[:1]
    for j in [FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, *puz[:1], *dbg[:1], *extras]:
        if j.exists(): shutil.copy2(j, rdir / "mods" / j.name)
    live_out = OUT / "item0-live"
    live_out.mkdir(exist_ok=True)
    pre_zip = OUT / "pre_mixin_forge.zip"
    base_args = [java17_exe(), "-Xmx2G", *jvm_thread_limit_args(2), f"-Dartynis.cache.dir={CACHE}", f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}", f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}", f"-Dartynis.remapped.dir={rdir / 'remapped'}"]
    subprocess.run([*base_args, f"-Dartynis.preMixinDump.out={pre_zip}", "-Dartynis.preMixinDump.exit=true", "-cp", os.pathsep.join([str(bld), *cp_entries]), "Task15LiveProbe", str(live_out), str(bld)], cwd=rdir, check=False)
    pr = subprocess.run([*base_args, "-cp", os.pathsep.join([str(bld), *cp_entries]), "Task15LiveProbe", str(live_out), str(bld)], cwd=rdir, capture_output=True, text=True, errors="replace")
    p0.append("LIVE STDOUT:" + NL + pr.stdout + NL + "STDERR:" + NL + pr.stderr)
    if (live_out / "inspector_report.txt").exists(): p0.append("INSPECTOR:" + NL + (live_out / "inspector_report.txt").read_text(encoding="utf-8"))
    for af in sorted(live_out.glob("*.adapted.class")):
        if "LivingEntityFabricMixin" in af.name or "OptionsMixin" in af.name:
            p0.append(f"=== ADAPTED {af.name} ===" + NL + javap(["-v", "-p", "-c", str(af)]))
    for pmf in sorted(live_out.glob("*.postmixin.class")):
        full_pm = javap(["-v", "-p", "-c", str(pmf)])
        kept = [ln for ln in full_pm.splitlines() if any(k in ln for k in ("puzzleslib", "debugify", "OptionsMixin", "LivingEntityFabricMixin"))]
        p0.append(f"=== POSTMIXIN {pmf.name} ===" + NL + NL.join(kept[:250]))
    (OUT / "item0_bytecode_and_loader.txt").write_text((NL + NL).join(p0), encoding="utf-8")

    lock = json.loads(LOCK_PATH.read_text(encoding="utf-8"))
    mods = [m for m in lock["mods"] if m["slug"] in {r[0] for r in EXAM_25}]
    mpaths, dpaths = ensure_jars_for_mods(mods, lock["deps"])
    by_slug = {m["slug"]: m for m in mods}
    v_jar = None
    for cand in sorted(CACHE.rglob("*.jar")):
        if "intermediary" in cand.name and ("client" in cand.name or "1.20.1" in cand.name):
            try:
                with zipfile.ZipFile(cand, "r") as zf:
                    if "net/minecraft/class_1309.class" in zf.namelist(): v_jar = cand; break
            except Exception: pass
    p1 = [f"v_jar={v_jar}, pre_zip={pre_zip.exists()}"]
    seen_m, seen_t = set(), set()
    with zipfile.ZipFile(USERDEV_JAR, "r") as uzf:
        unames = set(uzf.namelist())
        for idx, (slug, mcls, hname, tdot, tmeth, moj) in enumerate(EXAM_25, 1):
            m = by_slug[slug]
            jars = [mpaths[m["project_id"]], *(dpaths[d] for d in m.get("resolved_dep_pids", []) if d in dpaths)]
            p1.append(f"==== [{idx:02d}] {slug} :: {mcls}#{hname} -> {tdot}#{tmeth} ====")
            if (slug, mcls) not in seen_m:
                seen_m.add((slug, mcls))
                p1.append(dump_mixin(jars, mcls, False))
                if slug == "zume" and "zume_all" not in seen_t:
                    seen_t.add("zume_all")
                    with zipfile.ZipFile(jars[0], "r") as zzf:
                        for zn in sorted(zzf.namelist()):
                            if zn.endswith(".json"): p1.append(f"--- ZUME {zn} ---" + NL + zzf.read(zn).decode("utf-8", errors="replace"))
                            elif zn.endswith(".class") and "mixin" not in zn.lower():
                                with tempfile.TemporaryDirectory() as td:
                                    cf = Path(td) / "Z.class"; cf.write_bytes(zzf.read(zn))
                                    p1.append(f"--- ZUME {zn} ---" + NL + javap(["-p", "-c", str(cf)]))
            if (tdot, tmeth) not in seen_t:
                seen_t.add((tdot, tmeth))
                ti = tdot.replace(".", "/")
                pe = f"patches/{moj}.java.patch"
                if pe in unames: p1.append(f"--- PATCH {pe} ---" + NL + uzf.read(pe).decode("utf-8", errors="replace"))
                if v_jar: p1.append(f"--- VANILLA {ti}#{tmeth} ---" + NL + method_javap(v_jar, ti, tmeth))
                if pre_zip.exists(): p1.append(f"--- FORGE {ti}#{tmeth} ---" + NL + method_javap(pre_zip, ti, tmeth))
    (OUT / "item1_25_unresolved.txt").write_text(NL.join(p1), encoding="utf-8")

    fjars = [UNIVERSAL_JAR, FORGE_CLIENT_JAR, *sorted(FORGE_LIBS.rglob("*.jar"))]
    p3 = [javap(["-p", "-c", "-l", "-cp", os.pathsep.join(str(x) for x in fjars if x.exists()),
                 "net.minecraftforge.resource.PathPackResources",
                 "net.minecraftforge.resource.DelegatingPackResources",
                 "net.minecraftforge.resource.ResourcePackLoader",
                 "net.minecraft.FileUtil"])]
    if pre_zip.exists():
        for ci in ("net/minecraft/class_155", "net/minecraft/class_3262", "net/minecraft/class_3294", "net/minecraft/class_6861"):
            p3.append(f"=== PRE-MIXIN {ci} ===" + NL + method_javap(pre_zip, ci, "*"))
    nr6 = next((g for g in build_groups(ensure_external_deps()) if g["name"] == "NR6"), None)
    if nr6:
        with tempfile.TemporaryDirectory() as td:
            cf = Path(td) / "H.class"
            for jp in nr6["jars"]:
                if "fabric-api" in jp.name: continue
                opened = walk_jars(jp)
                try:
                    for lbl, zf in opened:
                        for n in zf.namelist():
                            if n.endswith(".class"):
                                raw = zf.read(n)
                                if any(t in raw for t in (b"method_14411", b"method_14408", b"method_41265", b"libIPN-logo")):
                                    cf.write_bytes(raw)
                                    p3.append(f"--- NR6 HIT {lbl} :: {n} ---" + NL + javap(["-p", "-c", str(cf)]))
                finally:
                    for _, z in opened: z.close()
    (OUT / "item3_nr6_pathpack.txt").write_text(NL.join(p3), encoding="utf-8")

if __name__ == "__main__":
    main()
