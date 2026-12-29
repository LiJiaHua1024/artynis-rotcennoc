"""Task 13 verifier: handwritten client-conflict and reach-distance methods.

The first reach group (rserver) follows the Stage 3/4 two-commit workflow:
  --phase tests:
    1. Clean Real Forge baseline succeeds for s16_reach_server.
    2. Every rserver Forge single-hunk revert is caught by fast-catalog patch-reverts.
    3. testmods/fabric-reach-test passes on Pure Fabric.
    4. Stripping each targeted injection from that test mod makes it fail.
  --phase impl:
    1. Fabric+Artynis matches the Real Forge scenario trace through CompareMain.
    2. fabric-reach-test on Fabric+Artynis exactly matches Pure Fabric with no extra ERRORs.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

from dump_real_forge_classes import find_jar
from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    java17_exe,
    javac17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_fabric_api import get_fabric_classpath
from verify_bytecode import build_fabric_client_classpath
from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_client, launch_fabric_server, run_proc, write_client_options
from verify_task07_c5_top100_worldrun import filter_extra_errors
from verify_task09_repros import FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, build_fabric_repro
from verify_world_run import diff_records, extract_warn_error_records

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task13-conflicts"

RULES_JSON = ROOT / "verifier" / "rules.json"
CLIENT_RULES_JSON = ROOT / "verifier" / "client-rules.json"
MUTATIONS_JSON = ROOT / "verifier" / "mutations.json"
CLIENT_MUTATIONS_JSON = ROOT / "verifier" / "client-mutations.json"
CLIENT_SCENARIOS_TXT = ROOT / "verifier" / "client-scenarios.txt"
VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
FABRIC_REACH_DIR = ROOT / "testmods" / "fabric-reach-test"
FABRIC_REACH_JAR = FABRIC_REACH_DIR / "build" / "libs" / "fabric-reach-test-0.1.0.jar"
STRIPPER_BUILD = CACHE / "tools-build" / "fabric-mixin-stripper"
SEED = "20261226"

# Match ForgeClientRunner's deterministic audio environment: without a null OpenAL
# driver headless CI fails to open an audio device and SoundEngine.play short-circuits
# at its loaded guard before the csound probe can exercise the streaming anchor.
os.environ.setdefault("ALSOFT_DRIVERS", "null")

GROUPS: dict[str, dict] = {