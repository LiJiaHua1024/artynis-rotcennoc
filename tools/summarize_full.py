"""Aggregate and strictly verify all sharded and non-sharded outputs from the full CI workflow.

Fails (exit 1) if any expected shard is missing, empty, or corrupted, if any check failed,
or if any mutation marked expectedCatchable=false (normal) was actually caught by the verifier.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path

from env_utils import gradlew_cmd, jdk17_env, run_subprocess

ROOT = Path(__file__).resolve().parent.parent


def _load_json(path: Path) -> tuple[dict | None, str | None]:
    if not path.exists():
        return None, f"Missing report file: {path}"
    raw = path.read_text(encoding="utf-8", errors="replace").strip()
    if not raw:
        return None, f"Empty report file: {path}"
    try:
        return json.loads(raw), None
    except json.JSONDecodeError as exc:
        return None, f"Corrupt JSON in {path}: {exc}"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--suite", default="all")
    parser.add_argument("--collected-dir", required=True)
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--mod-audit-shards", type=int, default=2)
    parser.add_argument("--determinism-shards", type=int, default=4)
    parser.add_argument("--determinism-runs", type=int, default=20)
    parser.add_argument("--patch-reverts-shards", type=int, default=4)
    parser.add_argument("--adversarial-shards", type=int, default=3)
    args = parser.parse_args()

    suite = args.suite
    collected = Path(args.collected_dir).resolve()
    out_dir = Path(args.out_dir).resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    env = jdk17_env()
    gradlew = gradlew_cmd(ROOT)
    py = sys.executable

    errors: list[str] = []
    sections: dict[str, dict] = {}
    md_lines: list[str] = [f"# Full Verification Summary (`suite={suite}`)", ""]

    run_task02_bc = suite in ("all", "task02", "client-bytecode")
    run_mod_audit = suite in ("all", "task02", "mod-audit")
    run_det = suite in ("all", "verifier", "determinism")
    run_patch = suite in ("all", "verifier", "patch-reverts")
    run_adv = suite in ("all", "verifier", "adversarial")

    # 0. Prepare outputs (random trace check & return changes)
    prep_dir = collected / "prepare-reports"
    if suite in ("all", "verifier"):
        rc_data, rc_err = _load_json(prep_dir / "random-check.json")
        if rc_err:
            errors.append(f"random-trace-check: {rc_err}")
            sections["random_trace_check"] = {"passed": False, "error": rc_err}
        else:
            ok = bool(rc_data.get("passed")) and rc_data.get("caught") == rc_data.get("total")
            if not ok:
                errors.append(f"random-trace-check failed: {rc_data}")
            sections["random_trace_check"] = rc_data
            md_lines.append(
                f"- **Random trace check**: {rc_data.get('caught')}/{rc_data.get('total')} "
                f"({'PASS' if ok else 'FAIL'})"
            )

    if suite in ("all", "task02"):
        ret_data, ret_err = _load_json(prep_dir / "return_count_changes.json")
        if ret_err:
            errors.append(f"return-count-changes: {ret_err}")
        else:
            s = ret_data.get("summary", {})
            sections["return_count_changes"] = s
            md_lines.append(
                f"- **RETURN/TAIL count changes**: total={s.get('total_methods')}, "
                f"non-render={s.get('methods_with_non_render_mod')}, "
                f"replace+non-render={s.get('replace_methods_with_non_render_mod')}"
            )

    # 1. Client bytecode & Fabric API audit
    if run_task02_bc:
        bc_dir = collected / "client-bytecode-reports"
        bc_data, bc_err = _load_json(bc_dir / "bytecode_verify.json")
        if bc_err:
            errors.append(f"client-bytecode: {bc_err}")
            sections["client_bytecode"] = {"passed": False, "error": bc_err}
        else:
            ok = bool(bc_data.get("passed"))
            if not ok:
                errors.append(f"client-bytecode failed: mismatches={bc_data.get('instruction_mismatch_count')}, asm={bc_data.get('asm_verify_error_count')}, field={bc_data.get('field_ref_error_count')}")
            sections["client_bytecode"] = bc_data
            md_lines.append(
                f"- **Client bytecode (Xvfb+Mesa)**: {bc_data.get('replace_methods_matched')}/{bc_data.get('replace_methods_checked')} replace methods, "
                f"{bc_data.get('classes_checked')}+{bc_data.get('added_classes_checked')} classes, "
                f"errors={bc_data.get('asm_verify_error_count')} ({'PASS' if ok else 'FAIL'})"
            )

        fapi_data, fapi_err = _load_json(bc_dir / "fabric_api_audit_summary.json")
        if fapi_err:
            errors.append(f"fabric-api-audit: {fapi_err}")
            sections["fabric_api_audit"] = {"passed": False, "error": fapi_err}
        else:
            c_diff = fapi_data.get("client", {}).get("diff", {})
            s_diff = fapi_data.get("server", {}).get("diff", {})
            ok = (
                c_diff.get("status") == "ok"
                and s_diff.get("status") == "ok"
                and c_diff.get("new_mixin_failure_count") == 0
                and c_diff.get("new_load_error_count") == 0
                and s_diff.get("new_mixin_failure_count") == 0
                and s_diff.get("new_load_error_count") == 0
            )
            if not ok:
                errors.append(f"fabric-api-audit failed: client={c_diff.get('status')}/{c_diff.get('new_mixin_failure_count')}, server={s_diff.get('status')}/{s_diff.get('new_mixin_failure_count')}")
            sections["fabric_api_audit"] = {
                "passed": ok,
                "client_targets": c_diff.get("engine_targets"),
                "server_targets": s_diff.get("engine_targets"),
                "client_new_failures": c_diff.get("new_mixin_failure_count"),
                "server_new_failures": s_diff.get("new_mixin_failure_count"),
            }
            md_lines.append(
                f"- **Fabric API audit**: client={c_diff.get('engine_targets')} targets (new={c_diff.get('new_mixin_failure_count')}), "
                f"server={s_diff.get('engine_targets')} targets (new={s_diff.get('new_mixin_failure_count')}) ({'PASS' if ok else 'FAIL'})"
            )

    # 2. Top-100 mod audit shard merge
    if run_mod_audit:
        mod_out = out_dir / "top100_audit_merged.json"
        mod_dir = collected / "mod-audit-shards"
        proc = run_subprocess(
            [
                py,
                str(ROOT / "tools" / "run_top100_audit.py"),
                "--merge-dir", str(mod_dir),
                "--expected-shards", str(args.mod_audit_shards),
                "--out", str(mod_out),
            ],
            cwd=ROOT,
            env=env,
        )
        m_data, m_err = _load_json(mod_out)
        if proc.returncode != 0 or m_err or not (m_data and m_data.get("merge", {}).get("passed")):
            errors.append(f"mod-audit merge failed (rc={proc.returncode}): {m_err or (m_data or {}).get('merge', {}).get('errors')}")
        if m_data:
            sections["mod_audit"] = {"summary": m_data.get("summary"), "merge": m_data.get("merge")}
            s = m_data.get("summary", {})
            mg = m_data.get("merge", {})
            md_lines.append(
                f"- **Top-100 mod audit**: shards={mg.get('found_shards')}/{mg.get('expected_shards')}, "
                f"groups={s.get('groups_total')}, crashed={s.get('groups_crashed')}, "
                f"new_non_render={s.get('unique_new_failures_non_render')}, "
                f"new_render={s.get('unique_new_failures_render')} ({'PASS' if mg.get('passed') else 'FAIL'})"
            )

    # 3. Determinism 20x shard merge
    if run_det:
        det_out = out_dir / "determinism_merged.json"
        det_dir = collected / "determinism-shards"
        v_args = (
            f"merge-determinism --shards-dir {det_dir} "
            f"--expected-shards {args.determinism_shards} "
            f"--expected-runs {args.determinism_runs} "
            f"--out {det_out}"
        )
        proc = run_subprocess(
            [*gradlew, "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs={v_args}"],
            cwd=ROOT,
            env=env,
        )
        d_data, d_err = _load_json(det_out)
        if proc.returncode != 0 or d_err or not (d_data and d_data.get("passed")):
            errors.append(f"determinism merge failed (rc={proc.returncode}): {d_err or (d_data or {}).get('errors')}")
        if d_data:
            sections["determinism"] = d_data
            md_lines.append(
                f"- **Determinism**: shards={d_data.get('foundShards')}/{d_data.get('expectedShards')}, "
                f"zeroDiff={d_data.get('zeroDiffRuns')}/{d_data.get('expectedRuns')}, "
                f"meanBoot1={d_data.get('meanBoot1Ms', 0):.0f}ms, meanBoot2={d_data.get('meanBoot2Ms', 0):.0f}ms "
                f"({'PASS' if d_data.get('passed') else 'FAIL'})"
            )

    # 4. Patch reverts shard merge
    if run_patch:
        pr_out = out_dir / "patch_reverts_merged.json"
        pr_dir = collected / "patch-reverts-shards"
        v_args = (
            f"merge-mutations patch-reverts "
            f"--catalog {ROOT / 'verifier' / 'mutations.json'} "
            f"--shards-dir {pr_dir} "
            f"--expected-shards {args.patch_reverts_shards} "
            f"--out {pr_out}"
        )
        proc = run_subprocess(
            [*gradlew, "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs={v_args}"],
            cwd=ROOT,
            env=env,
        )
        p_data, p_err = _load_json(pr_out)
        if proc.returncode != 0 or p_err or not (p_data and p_data.get("passed")):
            errors.append(f"patch-reverts merge failed (rc={proc.returncode}): {p_err or (p_data or {}).get('errors')}")
        if p_data:
            sections["patch_reverts"] = p_data
            md_lines.append(
                f"- **Patch reverts**: shards={p_data.get('foundShards')}/{p_data.get('expectedShards')}, "
                f"caught={p_data.get('caughtCount')}/{p_data.get('expectedCatchableCount')}, "
                f"unobs={p_data.get('unobservableCount')}, mislabeled={p_data.get('mislabeledCount')} "
                f"({'PASS' if p_data.get('passed') else 'FAIL'})"
            )

    # 5. Adversarial mutations shard merge
    if run_adv:
        adv_out = out_dir / "adversarial_merged.json"
        adv_dir = collected / "adversarial-shards"
        v_args = (
            f"merge-mutations adversarial "
            f"--catalog {ROOT / 'verifier' / 'adversarial-mutations.json'} "
            f"--shards-dir {adv_dir} "
            f"--expected-shards {args.adversarial_shards} "
            f"--out {adv_out}"
        )
        proc = run_subprocess(
            [*gradlew, "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs={v_args}"],
            cwd=ROOT,
            env=env,
        )
        a_data, a_err = _load_json(adv_out)
        if proc.returncode != 0 or a_err or not (a_data and a_data.get("passed")):
            errors.append(f"adversarial merge failed (rc={proc.returncode}): {a_err or (a_data or {}).get('errors')}")
        if a_data:
            sections["adversarial"] = a_data
            md_lines.append(
                f"- **Adversarial mutations**: shards={a_data.get('foundShards')}/{a_data.get('expectedShards')}, "
                f"caught={a_data.get('caughtCount')}/{a_data.get('expectedCatchableCount')}, "
                f"mislabeled={a_data.get('mislabeledCount')} "
                f"({'PASS' if a_data.get('passed') else 'FAIL'})"
            )

    passed = len(errors) == 0
    summary = {
        "suite": suite,
        "passed": passed,
        "error_count": len(errors),
        "errors": errors,
        "sections": sections,
    }
    (out_dir / "full_summary.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    md_lines.append("")
    if errors:
        md_lines.append("## Failures")
        for e in errors:
            md_lines.append(f"- {e}")
    else:
        md_lines.append("**Overall: PASS (0 errors)**")

    md_text = "\n".join(md_lines) + "\n"
    (out_dir / "summary.md").write_text(md_text, encoding="utf-8")
    step_summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if step_summary:
        with open(step_summary, "a", encoding="utf-8") as sf:
            sf.write(md_text)

    print(md_text, flush=True)
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
