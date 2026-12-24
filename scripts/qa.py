"""在本机启动一次性 H2 内存库。每组独立启动，不接受外部站点或数据库地址。"""
import argparse
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time
from urllib.request import urlopen

from share import java_binary

ROOT = Path(__file__).resolve().parents[1]
BROWSER = ("phase-one", "phase-two", "phase-three", "phase-four", "phase-six", "phase-ten", "quality")
SUITES = ("smoke", "cache", *BROWSER, "load", "warm")


def check(name, jar):
    env = {k: v for k, v in os.environ.items()
           if not k.upper().startswith(("TRADE_", "SPRING_", "SERVER_", "ADMIN_PASSWORD", "REGISTRATION_CODE"))}
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = str(sock.getsockname()[1])
    env.update(CT_PORT=port, NO_PROXY="localhost,127.0.0.1", JWT_SECRET=secrets.token_hex(32))
    if name in BROWSER:
        cmd = ["node", "scripts/" + name + ".cjs", port]
    elif name == "cache":
        cmd = [sys.executable, "-X", "utf8", "scripts/cache_smoke.py", port]
    elif name in ("load", "warm"):
        cmd = [env.get("K6_BIN", "k6"), "run", "-q", "--no-usage-report", "scripts/load.js"]
    else:
        cmd = [sys.executable, "-X", "utf8", "scripts/smoke.py", port]
    print("RUN", name, flush=True)
    with tempfile.TemporaryDirectory(prefix="campus-qa-") as folder:
        with (Path(folder) / "server.log").open("w+b") as log:
            app = subprocess.Popen([
                java_binary(), "-XX:+UseSerialGC", "-XX:ActiveProcessorCount=1", "-Xmx180m",
                "-jar", str(jar), "--spring.profiles.active=local", "--server.address=127.0.0.1",
                "--server.port=" + port,
                "--spring.datasource.url=jdbc:h2:mem:qa;MODE=MySQL;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=10000"
            ], env=env, cwd=folder, stdout=log, stderr=subprocess.STDOUT)
            try:
                for _ in range(120):
                    if app.poll() is not None:
                        log.seek(0)
                        print(log.read().decode("utf8", errors="replace")[-1700:])
                        raise RuntimeError("QA server failed to start")
                    try:
                        with urlopen("http://127.0.0.1:" + port + "/readyz", timeout=2) as res:
                            if res.status == 204:
                                break
                    except OSError:
                        pass
                    time.sleep(1)
                else:
                    raise TimeoutError("QA server not ready")
                # 保持同一 JVM。每轮使用全新的账号和商品，前两轮预热也必须通过库存检查。
                if name == "warm":
                    for i in range(2):
                        print("Warm-up", i + 1, flush=True)
                        subprocess.run(cmd, check=True, env=env, cwd=ROOT, timeout=180,
                                       stdout=subprocess.DEVNULL)
                for i in range(3 if name == "warm" else 1):
                    if name == "warm":
                        print("Measurement", i + 1, flush=True)
                    subprocess.run(cmd, check=True, env=env, cwd=ROOT, timeout=180)
            finally:
                if app.poll() is None:
                    app.terminate()
                    try:
                        app.wait(timeout=15)
                    except subprocess.TimeoutExpired:
                        app.kill()
                        app.wait()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suites", nargs="*", help=", ".join(SUITES))
    parser.add_argument("--jar", type=Path, default=ROOT / "campus-trade.jar")
    args = parser.parse_args()
    if not args.jar.is_file() or not set(args.suites).issubset(SUITES):
        parser.error("请检查 JAR 路径和测试组名称")
    os.environ["NO_PROXY"] = "localhost,127.0.0.1"
    failed = []
    for suite in args.suites or ["smoke"]:
        try:
            check(suite, args.jar.resolve())
            print("PASS", suite, flush=True)
        except (OSError, RuntimeError, subprocess.SubprocessError) as error:
            print("FAIL", suite, error, flush=True)
            failed.append(suite)
    if failed:
        sys.exit("Failed: " + ", ".join(failed))
