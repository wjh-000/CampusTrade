"""独立 Compose 项目。随机密码与端口，不读取开发者的 .env，不复用已有数据卷。"""
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
project = "ctcheck" + secrets.token_hex(8)
env = os.environ.copy()
for key in list(env):
    if key.startswith(("COMPOSE_", "TRADE_")):
        del env[key]
for key in ("DB_PASSWORD", "MYSQL_ROOT_PASSWORD", "REDIS_PASSWORD", "JWT_SECRET", "ADMIN_PASSWORD"):
    env[key] = secrets.token_hex(24) + "Ct9!"
with socket.socket() as sock:
    sock.bind(("127.0.0.1", 0))
    env["APP_PORT"] = str(sock.getsockname()[1])


def compose(*args, capture=False):
    command = ["docker", "compose", "-p", project, "--env-file", empty,
               "-f", str(ROOT / "compose.yaml"), *args]
    return subprocess.run(command, cwd=ROOT, env=env, check=True, text=True,
                          stdout=subprocess.PIPE if capture else None).stdout


def redis(command):
    return compose("exec", "-T", "redis", "sh", "-ec",
                   'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli ' + command, capture=True).strip()


with tempfile.TemporaryDirectory() as directory:
    empty = str(Path(directory) / "empty.env")
    Path(empty).touch()
    compose("config", "--quiet")
    if "--config-only" in sys.argv:
        print("PASS Compose configuration only")
        sys.exit(0)
    subprocess.run(["docker", "info", "--format", "{{.ServerVersion}}"], check=True)
    try:
        compose("up", "--build", "--wait", "--wait-timeout", "300")
        compose("ps")
        subprocess.run([sys.executable, "smoke.py", env["APP_PORT"]], cwd=ROOT/"scripts", check=True)
        subprocess.run([sys.executable, "growth-smoke.py", env["APP_PORT"]],
                       cwd=ROOT/"scripts", env=env, check=True)
        subprocess.run([sys.executable, "community-smoke.py", env["APP_PORT"]],
                       cwd=ROOT/"scripts", env=env, check=True)
        subprocess.run([sys.executable, "exchange-smoke.py", env["APP_PORT"]],
                       cwd=ROOT/"scripts", env=env, check=True)
        with urlopen("http://127.0.0.1:" + env["APP_PORT"] + "/api/items/hot", timeout=10) as response:
            assert response.status == 200
        assert redis("ping") == "PONG"
        assert int(redis("ttl ct:v1:hot")) > 0
        print("PASS Redis contains a live product cache entry")
        sql = 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -ucampus -N campus_trade -e "SELECT COUNT(*) FROM trade_order"'
        count = compose("exec", "-T", "mysql", "sh", "-ec", sql, capture=True)
        assert int(count) >= 7
        compose("restart", "app")
        compose("up", "--wait", "--wait-timeout", "180", "--no-build")
        assert compose("exec", "-T", "mysql", "sh", "-ec", sql, capture=True) == count
        with urlopen("http://127.0.0.1:" + env["APP_PORT"] + "/api/items", timeout=10) as response:
            assert json.load(response)["data"]["total"] >= 1
        print("PASS app restart, readiness and MySQL order count", count.strip())
    finally:
        # 只回收这个随机项目生成的容器、镜像、网络和数据库卷。
        compose("down", "--volumes", "--rmi", "local")
