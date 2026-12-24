#!/usr/bin/env python3
"""本地构建测试。默认全量执行，单项参数仅用于排错。"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
LOGS = ROOT / ".tmp/ops/build-logs"
JAR = ROOT / "backend/target/file-sync-system-1.0.0-SNAPSHOT.jar"
FRONT = ROOT / "frontend"
WINDOWS = os.name == "nt"


def run(name, cwd, *args, env=None):
    log = LOGS / (name + ".log")
    print(f"[{name}] {' '.join(args)} -> {log}", flush=True)
    start = time.monotonic()
    with log.open("wb") as out:
        result = subprocess.run(args, cwd=cwd, stdout=out, stderr=subprocess.STDOUT, env=env)
    print(f"[{name}] rc={result.returncode} ({time.monotonic()-start:.1f}s)")
    if result.returncode:
        from collections import deque
        with log.open(encoding="utf-8", errors="replace") as src:
            print("".join(deque(src, 30)))
        result.check_returncode()
    if name == "mvn-test":
        with log.open(encoding="utf-8", errors="replace") as src:
            for line in src:
                if line.startswith("[INFO] Tests run:") and "Time elapsed" not in line:
                    print(line.strip())


def check_jar():
    if not JAR.is_file() or not JAR.stat().st_size:
        raise ValueError(f"JAR 缺失或为空 {JAR}")
    digest = hashlib.sha256()
    with JAR.open("rb") as src:
        for chunk in iter(lambda: src.read(1024 * 1024), b""):
            digest.update(chunk)
    print(f"{JAR.name} size={JAR.stat().st_size} sha256={digest.hexdigest()}")


def check_frontend():
    dist = FRONT / "dist"
    html = (dist / "index.html").read_text(encoding="utf-8")
    refs = re.findall(r'assets/index-[\w-]+\.(?:js|css)', html)
    if not any(ref.endswith(".js") for ref in refs):
        raise ValueError("dist/index.html 缺少 JS 入口")
    for ref in refs:
        if not (dist / ref).is_file() or not (dist / ref).stat().st_size:
            raise ValueError(f"前端入口缺失或为空 {ref}")
    print("dist 文件数", sum(p.is_file() for p in dist.rglob("*")), "入口", *refs)


def main():
    steps = ["maven", "package", "go", "frontend"]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--install", action="store_true", help="前端构建前执行 npm install")
    parser.add_argument("steps", nargs="*", metavar="STEP", help=", ".join(steps))
    args = parser.parse_args()
    selected = args.steps or steps
    if set(selected) - set(steps):
        parser.error("可用步骤 " + ", ".join(steps))
    LOGS.mkdir(parents=True, exist_ok=True)
    mvn = os.getenv("MVN_CMD") or (shutil.which("mvn.cmd") or
          r"mvn.cmd" if WINDOWS else "mvn")
    if "maven" in selected:
        run("mvn-test", ROOT, mvn, "-B", "-pl", "backend", "-am", "test")
    if "package" in selected:
        run("mvn-package", ROOT, mvn, "-B", "package", "-DskipTests")
        check_jar()
    if "go" in selected:
        for task in ("build", "vet", "test"):
            run("go-" + task, ROOT / "crawler-worker-go", "go", task, "./...")
    if "frontend" in selected:
        npm = shutil.which("npm.cmd" if WINDOWS else "npm") or "npm"
        if args.install or not (FRONT / "node_modules/vite/package.json").is_file():
            run("frontend-install", FRONT, npm, "install")
        # 将 esbuild 的临时文件留在仓库内，避免共用 Windows 系统临时目录。
        temp = str(ROOT / ".tmp")
        env = dict(os.environ, TMP=temp, TEMP=temp, TMPDIR=temp)
        run("frontend-build", FRONT, npm, "run", "build", env=env)
        check_frontend()
    print("检查通过", ", ".join(step for step in steps if step in selected))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(f"构建检查失败 {exc}")
