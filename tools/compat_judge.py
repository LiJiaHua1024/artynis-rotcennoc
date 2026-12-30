"""Judge single-mod compat adapters (D30) and decide whether a pull request can merge (task 29).

    uv run --project tools python tools/compat_judge.py check --base B --head H --out DIR
    uv run --project tools python tools/compat_judge.py truth --bundle DIR/bundle --seed N --out T
    uv run --project tools python tools/compat_judge.py actual --bundle DIR/bundle --seed N --out A
    uv run --project tools python tools/compat_judge.py verdict --check DIR --truth T --actual A --out V
    uv run --project tools python tools/compat_judge.py selftest --cases static|all|id,id

"check" runs the static gates and builds the adapter without executing it. "truth" and "actual" run on
separate machines; only "actual" executes submission code. See verifier/compat-judge/FORMAT.md.
"""

from __future__ import annotations

import argparse
import sys
import traceback
from pathlib import Path

from compat_lib.common import CACHE, INVALID, PASS, REJECT, ROOT

EXIT = {PASS: 0, REJECT: 1, INVALID: 2}


def parser() -> argparse.ArgumentParser:
    top = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = top.add_subparsers(dest="command", required=True)
    p = commands.add_parser("check")
    p.add_argument("--base", required=True)
    p.add_argument("--head", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--allow-fixtures", action="store_true", help="self-tests and rehearsals only")
    for name in ("truth", "actual"):
        p = commands.add_parser(name)
        p.add_argument("--bundle", required=True)
        p.add_argument("--seed", type=int, required=True)
        p.add_argument("--out", required=True)
        p.add_argument("--isolate", choices=["none", "docker"], default="docker")
    p = commands.add_parser("verdict")
    p.add_argument("--check", required=True)
    p.add_argument("--truth", default="")
    p.add_argument("--actual", default="")
    p.add_argument("--out", required=True)
    p = commands.add_parser("selftest")
    p.add_argument("--cases", default="all")
    p.add_argument("--out", default="")
    p.add_argument("--isolate", choices=["none", "docker"], default="docker")
    p = commands.add_parser("resolve")
    p.add_argument("--event", required=True)
    p.add_argument("--repo", required=True)
    p = commands.add_parser("merge")
    p.add_argument("--repo", required=True)
    p.add_argument("--number", type=int, required=True)
    p.add_argument("--head-sha", required=True)
    p.add_argument("--base-sha", required=True, help="base commit that was judged against")
    p.add_argument("--result", required=True)
    p.add_argument("--automerge", default="")
    p.add_argument("--require-base-prefix", default="main")
    return top


def main(argv: list[str] | None = None) -> int:
    args = parser().parse_args(argv)
    try:
        if args.command == "check":
            from compat_lib.check import check

            check(ROOT, args.base, args.head, Path(args.out).resolve(), allow_fixtures=args.allow_fixtures)
            return 0
        if args.command in ("truth", "actual"):
            from compat_lib import runtime

            run = runtime.truth if args.command == "truth" else runtime.actual
            run(Path(args.bundle).resolve(), args.seed, Path(args.out).resolve(), args.isolate)
            return 0
        if args.command == "verdict":
            from compat_lib.verdict import judge

            verdict = judge(Path(args.check).resolve(), Path(args.truth).resolve() if args.truth else None,
                            Path(args.actual).resolve() if args.actual else None, Path(args.out).resolve())
            return EXIT[verdict["result"]]
        if args.command == "selftest":
            from compat_lib.selftest import run

            return run(args.cases, Path(args.out).resolve() if args.out else None, args.isolate)
        from compat_lib import pr

        if args.command == "resolve":
            pr.resolve(Path(args.event), args.repo)
            return 0
        return pr.merge(args.repo, args.number, args.head_sha, args.base_sha, args.result, args.automerge,
                        args.require_base_prefix)
    except Exception:  # the judge itself failed: never a verdict on the submission
        traceback.print_exc()
        return EXIT[INVALID]


if __name__ == "__main__":
    sys.exit(main())
