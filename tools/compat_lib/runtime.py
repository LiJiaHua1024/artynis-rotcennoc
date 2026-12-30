"""The two game machines: "truth" runs the mods on their own loader, "actual" runs them on Artynis.

Only "actual" executes submission code. Both get the same random arena, seed and player names, chosen
after the submission was fixed.
"""

from __future__ import annotations

import hashlib
import random
import shutil
import string
from pathlib import Path

from compat_lib.common import CACHE, Infrastructure, ROOT, read_json, write_json
from compat_lib.traces import completed, load_trace


def run_document(script: dict, seed: int) -> dict:
    rng = random.Random(hashlib.sha256(f"compat/{seed}".encode("ascii")).digest())
    return {
        "format": 1,
        "origin": [rng.randrange(-1500, 1500), rng.randrange(90, 120), rng.randrange(-1500, 1500)],
        "seed": rng.getrandbits(48),
        "levelSeed": rng.getrandbits(48),
        "player": "p" + "".join(rng.choice(string.ascii_lowercase) for _ in range(7)),
        "script": script,
    }


def server_scenarios() -> list[str]:
    text = (ROOT / "verifier" / "scenarios.txt").read_text(encoding="utf-8")
    return [line.strip() for line in text.splitlines() if line.strip() and not line.startswith("#")]


def _bundle(bundle: Path, work: Path) -> tuple[dict, dict, list[Path], list[Path]]:
    """Fetches the mods again on this machine, with the same checks, so no third-party jar travels."""
    from compat_lib.targets import resolve

    info = read_json(bundle / "bundle.json")
    script = read_json(bundle / "script.json")
    resolved = resolve(read_json(bundle / "spec.json"), work / "mods", allow_fixtures=info["allowFixtures"])
    if (resolved["targets"], resolved["deps"]) != (info["targets"], info["deps"]):
        raise Infrastructure("the mods differ from the ones the static gates checked")
    targets = [work / "mods" / t["file"] for t in info["targets"]]
    deps = [work / "mods" / name for name in info["deps"]]
    return info, script, targets, deps


def _work(out: Path) -> Path:
    work = CACHE / "compat" / "run" / out.name
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    return work


def _diff_and_drop_dumps(out: Path, bundle: Path, info: dict) -> None:
    """The class dumps hold Minecraft code: compare them here and delete them before anything is uploaded."""
    from compat_lib.scan import diff_dumps

    files = [out / "dump-with" / "premixin.zip", out / "dump-without" / "premixin.zip", out / "dump-with" / "vanilla.jar"]
    sec = bundle / "security-lists.json"
    allowed = set(info.get("adapterClasses", [])) | set(info.get("targetClasses", []))
    if all(f.is_file() for f in files):
        diff_dumps(*files, out / "generated.json",
                   security_lists_path=sec if sec.is_file() else None,
                   allowed_classes=allowed)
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
    info, script, targets, deps = _bundle(bundle, work)
    loader = info["loader"]
    runner = runner_jar(loader)
    document = run_document(script, seed)
    for tag, mods in (("truth-a", [runner, *targets, *deps]), ("truth-b", [runner, *targets, *deps]),
                      ("truth-notarget", [runner, *deps])):
        run_game(side="pure", loader=loader, run_dir=work / tag, out=out / tag, mods=mods, run_doc=document,
                 isolate=isolate)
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
    info, script, targets, deps = _bundle(bundle, work)
    loader = info["loader"]
    runner = runner_jar(loader)
    adapter = bundle / "adapter.jar"
    document = run_document(script, seed)

    def run(tag: str, mods: list[Path], doc: dict = document, dump: bool = False) -> None:
        run_game(side="ours", loader=loader, run_dir=work / tag, out=out / tag, mods=mods, run_doc=doc,
                 isolate=isolate, dump=dump)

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
        run(f"mismatch-{target['mod_id']}", [runner, changed, *others, *deps, adapter], doc=idle)
    run("dump-with", [runner, *targets, *deps, adapter], doc=idle, dump=True)
    run("dump-without", [runner, *targets, *deps], doc=idle, dump=True)
    _diff_and_drop_dumps(out, bundle, info)

    scenarios = server_scenarios()
    run_fixed_ours(work / "fixed-with", [*targets, *deps, adapter], scenarios, out / "fixed-with", isolate)
    run_fixed_ours(work / "fixed-without", [*targets, *deps], scenarios, out / "fixed-without", isolate)
    if any(not (out / "fixed-without" / f"{s}.jsonl").is_file() for s in scenarios):
        run_fixed_ours(work / "fixed-notarget", [], scenarios, out / "fixed-notarget", isolate)
