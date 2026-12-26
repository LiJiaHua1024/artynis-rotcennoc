"""Cross-platform JDK 17 resolution, local resource limits, and sharding helpers for tools/."""

from __future__ import annotations

import os
import platform
import re
import subprocess
import sys
from pathlib import Path
from typing import Sequence, TypeVar

T = TypeVar("T")

VERSION_17_RE = re.compile(r'(?:version\s+"17(?:[.\-+_"]|$)|openjdk\s+17(?:[.\-+_\s]|$))', re.IGNORECASE)


def is_windows() -> bool:
    return os.name == "nt"


def is_ci() -> bool:
    return (
        os.environ.get("CI", "").strip().lower() == "true"
        or os.environ.get("GITHUB_ACTIONS", "").strip().lower() == "true"
    )


def exe_name(base: str) -> str:
    return f"{base}.exe" if is_windows() else base


def mojang_os_name() -> str:
    if sys.platform.startswith("win"):
        return "windows"
    if sys.platform == "darwin":
        return "osx"
    return "linux"


def host_arch_kind() -> str:
    m = platform.machine().lower()
    if m in ("x86_64", "amd64", "x64"):
        return "x64"
    if m in ("aarch64", "arm64"):
        return "arm64"
    if m in ("i386", "i686", "x86"):
        return "x86"
    return m


def _check_jdk17_at(home: Path) -> tuple[bool, str]:
    java_exe = home / "bin" / exe_name("java")
    javac_exe = home / "bin" / exe_name("javac")
    if not java_exe.exists():
        return False, f"missing {java_exe}"
    if not javac_exe.exists():
        return False, f"missing {javac_exe} (full JDK 17 required, not JRE)"
    try:
        out = subprocess.check_output(
            [str(java_exe), "-version"],
            stderr=subprocess.STDOUT,
            text=True,
            timeout=15,
        )
    except Exception as exc:
        return False, f"failed to run {java_exe} -version: {exc}"
    first_line = out.strip().splitlines()[0] if out.strip() else ""
    if VERSION_17_RE.search(out):
        return True, first_line
    return False, f"expected Java 17, got: {first_line}"


def find_jdk17() -> Path:
    """Resolve JDK 17 strictly from JAVA_HOME and verify version is 17 (D2)."""
    env_home = os.environ.get("JAVA_HOME", "").strip()
    if not env_home:
        raise RuntimeError(
            "JAVA_HOME is not set. Set JAVA_HOME to a JDK 17 installation (D2)."
        )
    home = Path(env_home).expanduser().resolve()
    ok, detail = _check_jdk17_at(home)
    if not ok:
        raise RuntimeError(f"JAVA_HOME ({home}) is not a valid JDK 17: {detail}")
    return home


def java17_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("java"))


def javac17_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javac"))


def jdk17_env() -> dict[str, str]:
    jdk = find_jdk17()
    env = os.environ.copy()
    env["JAVA_HOME"] = str(jdk)
    env["PATH"] = str(jdk / "bin") + os.pathsep + env.get("PATH", "")
    return env


def gradlew_cmd(project_dir: Path) -> list[str]:
    if is_windows():
        bat = project_dir / "gradlew.bat"
        if not bat.exists():
            raise FileNotFoundError(f"Missing Gradle wrapper: {bat}")
        return [str(bat)]
    sh_script = project_dir / "gradlew"
    if not sh_script.exists():
        raise FileNotFoundError(f"Missing Gradle wrapper: {sh_script}")
    if not os.access(sh_script, os.X_OK):
        try:
            sh_script.chmod(sh_script.stat().st_mode | 0o111)
        except OSError:
            return ["sh", str(sh_script)]
    return [str(sh_script)]


def default_max_threads() -> int:
    """Local default caps each game JVM to 2 CPU threads; CI leaves uncapped unless specified."""
    return 0 if is_ci() else 2


def default_low_priority() -> bool:
    """Local default lowers process priority to keep desktop responsive."""
    return not is_ci()


def jvm_thread_limit_args(max_threads: int) -> list[str]:
    if max_threads <= 0:
        return []
    return [
        f"-XX:ActiveProcessorCount={max_threads}",
        f"-XX:CICompilerCount={max(2, max_threads)}",
        f"-XX:ParallelGCThreads={max_threads}",
        f"-XX:ConcGCThreads={max(1, max_threads // 2)}",
    ]


def require_explicit_local_full(allow_local_full: bool, task_name: str, hint: str = "") -> None:
    if is_ci() or allow_local_full:
        return
    msg = (
        f"[BLOCKED] Refusing to start full local run ({task_name}) without explicit opt-in (D18).\n"
        f"Full checks belong on GitHub Actions. To force a local run anyway, pass --allow-local-full."
    )
    if hint:
        msg += f"\nHint: {hint}"
    print(msg, file=sys.stderr, flush=True)
    sys.exit(2)


def _unix_lower_priority() -> None:
    try:
        os.nice(10)
    except OSError:
        pass


def run_subprocess(
    cmd: Sequence[str],
    *,
    cwd: Path | str | None = None,
    env: dict[str, str] | None = None,
    stdout=None,
    stderr=None,
    timeout: int | None = None,
    check: bool = False,
    low_priority: bool = False,
) -> subprocess.CompletedProcess:
    kwargs: dict = {
        "cwd": str(cwd) if cwd is not None else None,
        "env": env,
        "stdout": stdout,
        "stderr": stderr,
        "timeout": timeout,
        "check": check,
    }
    if low_priority:
        if is_windows():
            kwargs["creationflags"] = getattr(subprocess, "BELOW_NORMAL_PRIORITY_CLASS", 0x00004000)
        else:
            kwargs["preexec_fn"] = _unix_lower_priority
    return subprocess.run(list(cmd), **kwargs)


def parse_shard(spec: str | None) -> tuple[int, int] | None:
    if not spec:
        return None
    parts = spec.strip().split("/")
    if len(parts) != 2:
        raise ValueError(f"Invalid --shard value {spec!r}; expected <index>/<total> (1-based, e.g. 1/3)")
    idx = int(parts[0])
    total = int(parts[1])
    if total < 1 or idx < 1 or idx > total:
        raise ValueError(f"Invalid --shard bounds {spec!r}; require 1 <= index <= total")
    return idx, total


def select_shard_items(items: Sequence[T], shard_index: int, shard_total: int) -> list[T]:
    if shard_total < 1 or shard_index < 1 or shard_index > shard_total:
        raise ValueError(f"Invalid shard {shard_index}/{shard_total}")
    return [item for i, item in enumerate(items) if (i % shard_total) == (shard_index - 1)]
