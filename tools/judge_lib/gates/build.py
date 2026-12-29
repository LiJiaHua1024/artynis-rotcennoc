"""The submission compiles together with the trusted kernel."""

from judge_lib.common import JudgeContext, gate_result

NAME = "build"
ORDER = 0
STAGE = "build"


def evaluate(ctx: JudgeContext) -> dict:
    built = ctx.build
    return gate_result(NAME, built["status"], built["summary"], evidence=built.get("evidence", []))
