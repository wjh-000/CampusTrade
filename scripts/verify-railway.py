"""用一次性 Docker 卷模拟免费单实例。只绑定本机随机端口，无需 Railway 账户。"""
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import time
from urllib.request import urlopen

from pilot_smoke import check

os.chdir(Path(__file__).resolve().parents[1])
os.environ["NO_PROXY"] = "localhost,127.0.0.1"
name = "ctfree" + secrets.token_hex(8)
env = {**os.environ, "PORT": "23917", "RAILWAY_VOLUME_MOUNT_PATH": "/data",
       "REGISTRATION_CODE": secrets.token_urlsafe(18)}
keys = ("DB_PASSWORD", "ADMIN_PASSWORD", "JWT_SECRET")
for key in keys:
    env[key] = secrets.token_hex(32)
variables = [part for key in (*keys, "REGISTRATION_CODE", "PORT", "RAILWAY_VOLUME_MOUNT_PATH")
             for part in ("-e", key)]


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True, env=env).strip()


def start():
    docker("run", "-d", "--name", name, "--cpus=1", "--memory=475m", "--memory-swap=475m",
           "-v", name + ":/data", "-p", "127.0.0.1::23917", *variables, name)
    port = docker("port", name, "23917/tcp").split(":")[-1]
    for _ in range(120):
        if docker("inspect", "-f", "{{.State.Running}}", name) != "true":
            raise RuntimeError("Free service exited")
        try:
            with urlopen("http://127.0.0.1:" + port + "/healthz", timeout=2) as res:
                if res.status == 200:
                    assert "Uid:\t10001\t10001" in docker("exec", name, "cat", "/proc/1/status")
                    return port
        except OSError:
            pass
        time.sleep(2)
    raise RuntimeError("Readiness timeout")


def stop():
    docker("stop", "-t", "35", name)
    docker("rm", name)


if __name__ == "__main__":
    config = json.loads(Path("railway.json").read_text())
    assert config["deploy"]["healthcheckPath"] == "/healthz"
    assert config["deploy"]["numReplicas"] == 1
    subprocess.run(["docker", "build", "-t", name, "-f", config["build"]["dockerfilePath"], "."], check=True)
    docker("volume", "create", name)
    try:
        missing = subprocess.run(["docker", "run", "--rm", *variables, name], timeout=30,
                                 env=env, text=True, capture_output=True)
        assert missing.returncode == 1 and "persistent volume" in missing.stderr
        print("PASS missing mount rejected", flush=True)
        port = start()
        creds, token = check(port, env["REGISTRATION_CODE"])
        from smoke import call
        peak = docker("exec", name, "sh", "-c", "cat /sys/fs/cgroup/memory.peak 2>/dev/null || echo unavailable")
        print("First container cgroup memory.peak (bytes):", peak, flush=True)
        stop()
        port = start()
        import smoke
        smoke.base = "http://127.0.0.1:" + port + "/api"
        assert call("/auth/login", body=creds)["token"]
        orders = call("/orders", token)
        assert orders["total"] == 1 and orders["rows"][0]["status"] == "COMPLETED"
        print("PASS 475 MiB, 1 CPU, persistent login and completed order after re-creation", flush=True)
        stop()
    except Exception:
        result = subprocess.run(["docker", "logs", "--tail", "65", name], capture_output=True, text=True)
        log = result.stdout + result.stderr
        for key in (*keys, "REGISTRATION_CODE"):
            log = log.replace(env[key], "[hidden]")
        print(log, file=sys.stderr)
        raise
    finally:
        subprocess.run(["docker", "rm", "-f", name], capture_output=True)
        docker("volume", "rm", name)
        docker("image", "rm", name)
