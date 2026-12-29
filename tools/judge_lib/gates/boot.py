"""The submission side starts and reaches the harness."""

from judge_lib.common import INVALID, PASS, REJECT, JudgeContext, gate_result

NAME = "boot"
ORDER = 0
STAGE = "judge"
NEEDS_FORGE = False


def evaluate(ctx: JudgeContext) -> dict:
    run = ctx.run or {}
    log = run.get("log", "")
    if run.get("harnessError"):
        return gate_result(NAME, INVALID, f"the harness could not prepare the world: {run['harnessError']}",
                           evidence=[log])
    if run.get("reachedHarness"):
        return gate_result(NAME, PASS, "the game started and ran the cases", evidence=[log])
    return gate_result(NAME, REJECT, f"the game never reached the harness (exit {run.get('exitCode')}, "
                                     f"timed out: {run.get('timedOut')})", evidence=[log])
