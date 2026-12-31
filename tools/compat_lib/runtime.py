"""The two game machines: "truth" runs the mods on their own loader, "actual" runs them on Artynis.

Only "actual" executes submission code. Both get the same random arena, seed and player names, chosen
after the submission was fixed. Both attach CompatProbeAgent so mod-injected code execution and
return values are recorded across all scripts (D33, task 30 items 2 & 3).
"""

from __future__ import annotations

import hashlib
import random
import shutil
import string
from pathlib import Path

from compat_lib.common import CACHE, Infrastructure, ROOT, read_json, write_json
from compat_lib.traces import completed, load_trace


def run_document(scripts: dict[str, dict] | dict, seed: int) -> dict:
    rng = random.Random(hashlib.sha256(f"compat/{seed}".encode("ascii")).digest())
    if "steps" in scripts and isinstance(scripts.get("steps"), list):
        ordered = [("script.json", scripts)]
    else:
        names = sorted(scripts.keys(), key=lambda n: (0 if n == "script.json" else 1, n))
        ordered = [(name, scripts[name]) for name in names]
    return {
        "format": 2,
        "origin": [rng.randrange(-1500, 1500), rng.randrange(90, 120), rng.randrange(-1500, 1500)],
        "seed": rng.getrandbits(48),
        "levelSeed": rng.getrandbits(48),
        "player": "p" + "".join(rng.choice(string.ascii_lowercase) for _ in range(7)),
        "script": ordered[0][1] if ordered else {"format": 1, "radius": 1, "steps": []},
        "scripts": [{"name": name, "script": doc} for name, doc in ordered],
    }


def server_scenarios() -> list[str]:
    text = (ROOT / "verifier" / "scenarios.txt").read_text(encoding="utf-8")
    return [line.strip() for line in text.splitlines() if line.strip() and not line.startswith("#")]


def _bundle(bundle: Path, work: Path) -> tuple[dict, dict[str, dict], dict, list[Path], list[Path]]:
    """Fetches the mods again on this machine, with the same checks, so no third-party jar travels."""
    from compat_lib.targets import resolve

    info = read_json(bundle / "bundle.json")
    scripts_path = bundle / "scripts.json"
    scripts = read_json(scripts_path) if scripts_path.is_file() else {"script.json": read_json(bundle / "script.json")}
    cp_path = bundle / "checkpoints.json"
    checkpoints = read_json(cp_path) if cp_path.is_file() else {}
    resolved = resolve(read_json(bundle / "spec.json"), work / "mods", allow_fixtures=info["allowFixtures"])
    if (resolved["targets"], resolved["deps"]) != (info["targets"], info["deps"]):
        raise Infrastructure("the mods differ from the ones the static gates checked")
    targets = [work / "mods" / t["file"] for t in info["targets"]]
    deps = [work / "mods" / name for name in info["deps"]]
    return info, scripts, checkpoints, targets, deps


def _probe_args(checkpoints: dict, run_dir: Path, cfg_path: Path) -> list[str]:
    from compat_lib.build import probe_agent_jars

    mixins = checkpoints.get("allTargetMixins", [])
    forge_handlers = checkpoints.get("forgeEventHandlers", [])
    if not mixins and not forge_handlers:
        return []
    agent_jar, _ = probe_agent_jars()
    lines = [f"out={run_dir / 'compat-probe.json'}"]
    watched: set[str] = set()
    for m in mixins:
        for cls in (m.get("target_class_inter"), m.get("target_class_moj")):
            if cls and cls not in watched:
                watched.add(cls)
                lines.append(f"watch={cls}")
        lines.append("handler=" + "|".join([
            m["id"], m["mixin_class"], m["handler_name"], m["annotation"],
            m["target_method_inter"], m["target_method_srg"],
        ]))
    for fh in forge_handlers:
        lines.append("forgeHandler=" + "|".join([
            fh["id"], fh["class_internal"], fh["method_name"], fh["method_desc"],
        ]))
    cfg_path.parent.mkdir(parents=True, exist_ok=True)
    cfg_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return [f"-javaagent:{agent_jar}={cfg_path}"]


def _work(out: Path) -> Path:
    work = CACHE / "compat" / "run" / out.name
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    return work


def _diff_and_drop_dumps(out: Path, bundle: Path, info: dict) -> None:
    """The class dumps hold Minecraft code: compare them here and delete them before anything is uploaded."""
    from compat_lib.scan import analyze_forge_cost, diff_dumps

    with_zip = out / "dump-with" / "premixin.zip"
    without_zip = out / "dump-without" / "premixin.zip"
    vanilla_jar = out / "dump-with" / "vanilla.jar"
    sec = bundle / "security-lists.json"
    allowed = set(info.get("adapterClasses", [])) | set(info.get("targetClasses", []))
    if with_zip.is_file() and without_zip.is_file() and vanilla_jar.is_file():
        diff_dumps(with_zip, without_zip, vanilla_jar, out / "generated.json",
                   security_lists_path=sec if sec.is_file() else None,
                   allowed_classes=allowed)
        analyze_forge_cost(with_zip, without_zip, vanilla_jar, bundle / "adapter.jar", out / "forge-cost.json")
        old_zip = out / "dump-old" / "premixin.zip"
        old_adapter = bundle / "old-adapter.jar"
        if info.get("supersedes") and old_zip.is_file() and old_adapter.is_file():
            analyze_forge_cost(old_zip, without_zip, vanilla_jar, old_adapter, out / "old-forge-cost.json")
    for leftover in [*out.glob("*/premixin.zip"), *out.glob("*/vanilla.jar")]:
        leftover.unlink()


def truth(bundle: Path, seed: int, out: Path, isolate: str) -> None:
    from compat_lib.build import prepare_game, runner_jar
    from compat_lib.launch import run_game
    from judge_lib.launch import run_fixed_forge

    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    prepare_game()
    work = _work(out)
    info, scripts, checkpoints, targets, deps = _bundle(bundle, work)
    loader = info["loader"]
    runner = runner_jar(loader)
    document = run_document(scripts, seed)
    for tag, mods, probe in (("truth-a", [runner, *targets, *deps], True),
                             ("truth-b", [runner, *targets, *deps], True),
                             ("truth-notarget", [runner, *deps], False)):
        run_dir = work / tag
        extra = _probe_args(checkpoints, run_dir, work / f"probe-{tag}.txt") if probe else []
        run_game(side="pure", loader=loader, run_dir=run_dir, out=out / tag, mods=mods, run_doc=document,
                 isolate=isolate, extra_jvm_args=extra)
    result = run_fixed_forge(work / "fixed-forge", server_scenarios(), out / "fixed-forge", isolate)
    write_json(out / "fixed-forge" / "result.json", result)


def actual(bundle: Path, seed: int, out: Path, isolate: str) -> None:
    from compat_lib.build import prepare_game, runner_jar
    from compat_lib.launch import run_fixed_ours, run_game
    from compat_lib.targets import mutate_version

    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    prepare_game()
    work = _work(out)
    info, scripts, checkpoints, targets, deps = _bundle(bundle, work)
    loader = info["loader"]
    runner = runner_jar(loader)
    adapter = bundle / "adapter.jar"
    document = run_document(scripts, seed)

    def run(tag: str, mods: list[Path], doc: dict = document, dump: bool = False, probe: bool = True) -> None:
        run_dir = work / tag
        extra = _probe_args(checkpoints, run_dir, work / f"probe-{tag}.txt") if (probe and not dump) else []
        run_game(side="ours", loader=loader, run_dir=run_dir, out=out / tag, mods=mods, run_doc=doc,
                 isolate=isolate, dump=dump, extra_jvm_args=extra)

    def run_must_fail(tag: str, mods: list[Path]) -> None:
        """A run expected to fail gets a second try, so a flaky crash cannot pass for "needed"."""
        run(tag, mods)
        if not completed(load_trace(out / tag / "trace.json")):
            run(tag, mods)

    run("with", [runner, *targets, *deps, adapter])
    run_must_fail("without", [runner, *targets, *deps])
    for label in info["variants"]:
        run_must_fail(f"without-{label}", [runner, *targets, *deps, bundle / "variants" / f"{label}.jar"])
    idle = run_document({"format": 1, "radius": 1, "steps": []}, seed)
    for target, path in zip(info["targets"], targets):
        changed = work / f"mismatch-{target['mod_id']}.jar"
        mutate_version(path, changed, loader)
        others = [p for p in targets if p != path]
        run(f"mismatch-{target['mod_id']}", [runner, changed, *others, *deps, adapter], doc=idle, probe=False)
    run("dump-with", [runner, *targets, *deps, adapter], doc=idle, dump=True, probe=False)
    run("dump-without", [runner, *targets, *deps], doc=idle, dump=True, probe=False)
    if info.get("supersedes") and (bundle / "old-adapter.jar").is_file():
        run("dump-old", [runner, *targets, *deps, bundle / "old-adapter.jar"], doc=idle, dump=True, probe=False)
    _diff_and_drop_dumps(out, bundle, info)

    scenarios = server_scenarios()
    run_fixed_ours(work / "fixed-with", [*targets, *deps, adapter], scenarios, out / "fixed-with", isolate)
    run_fixed_ours(work / "fixed-without", [*targets, *deps], scenarios, out / "fixed-without", isolate)
    if any(not (out / "fixed-without" / f"{s}.jsonl").is_file() for s in scenarios):
        run_fixed_ours(work / "fixed-notarget", [], scenarios, out / "fixed-notarget", isolate)
