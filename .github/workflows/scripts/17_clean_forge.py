"""Generate seed cases and run clean real Forge on them (task 17 condition 3 baseline)."""
import json
import sys
from pathlib import Path

ROOT = Path.cwd()
sys.path.insert(0, str(ROOT / "tools"))
from judge_lib.common import read_json, write_json
from judge_lib.gates.random_input import forge_trace_problem
from judge_lib.launch import prepare, run_forge

seed = int(sys.argv[1])
prepare(with_patches=False)
cases = read_json(Path(".cache/judge/clean-plan/cases.json"))
traces = Path(".cache/judge/clean-traces")
res = run_forge(Path(".cache/judge/clean-run"), cases, traces, [])
problems = {}
for scenario in cases["scenarios"]:
    name = scenario["name"]
    problem = forge_trace_problem(traces / (name + ".jsonl"), len(scenario["cases"]))
    if problem:
        problems[name] = problem
write_json(Path(".cache/judge/clean-result.json"), {"run": res, "problems": problems})
if not res["reachedHarness"] or problems:
    print(json.dumps({"run": res, "problems": problems}, indent=2))
    sys.exit(1)
print("clean forge ok", len(cases["scenarios"]), "scenarios")
