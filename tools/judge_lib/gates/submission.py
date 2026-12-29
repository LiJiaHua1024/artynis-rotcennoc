"""The submission applies to the trusted base and only touches product sources."""

from judge_lib.common import JudgeContext, gate_result

NAME = "submission"
ORDER = 0
STAGE = "source"


def evaluate(ctx: JudgeContext) -> dict:
    composed = ctx.compose
    return gate_result(NAME, composed["status"], composed["summary"], changed=composed["changed"])
