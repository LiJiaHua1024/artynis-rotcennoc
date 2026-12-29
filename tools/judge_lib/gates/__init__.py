"""Gate discovery. Adding a gate means adding a module here; the entry point stays unchanged.

A gate module defines:
    NAME    gate name shown in verdicts
    ORDER   evaluation order
    STAGE   "source" (after composing, before building), "build" (after building the submission,
            before running it) or "judge" (after both sides ran)
    evaluate(ctx) -> dict from judge_lib.common.gate_result
and may define actual_jvm_args(ctx) / forge_jvm_args(ctx) to instrument a run.
"""

from __future__ import annotations

import importlib
import pkgutil

STAGES = ("source", "build", "judge")


def discover() -> list:
    modules = [importlib.import_module(f"{__name__}.{info.name}") for info in pkgutil.iter_modules(__path__)]
    gates = sorted((m for m in modules if hasattr(m, "NAME")), key=lambda m: (STAGES.index(m.STAGE), m.ORDER))
    names = [g.NAME for g in gates]
    if len(names) != len(set(names)):
        raise RuntimeError(f"Duplicate gate names: {names}")
    return gates
