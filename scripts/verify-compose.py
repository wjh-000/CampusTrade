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
for key in ("DB_PASSWORD", "MYSQL_ROOT_PASSWORD", "REDIS_PASSWORD", "MEDIA_PASSWORD", "MQ_PASSWORD", "JWT_SECRET", "ADMIN_PASSWORD"):
    env[key] = secrets.token_hex(24) + "Ct9!"
with socket.socket() as sock:
    sock.bind(("127.0.0.1", 0))
    env["APP_PORT"] = str(sock.getsockname()[1])


def compose(*args, capture=False):
    command = ["docker", "compose", "-p", project, "--env-file", empty,
               "-f", str(ROOT / "compose.yaml"), "-f", str(ROOT / "compose.plus.yaml"), *args]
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
    stage = "compose startup"
    try:
        compose("up", "--build", "--wait", "--wait-timeout", "300")
        compose("ps")
        stage = "smoke"
        subprocess.run([sys.executable, "smoke.py", env["APP_PORT"]], cwd=ROOT/"scripts", check=True)
        stage = "growth-smoke"
        subprocess.run([sys.executable, "growth-smoke.py", env["APP_PORT"]],
                       cwd=ROOT/"scripts", env=env, check=True)
        stage = "community-smoke"
        subprocess.run([sys.executable, "community-smoke.py", env["APP_PORT"]],
                       cwd=ROOT/"scripts", env=env, check=True)
        stage = "exchange-smoke"
        subprocess.run([sys.executable, "exchange-smoke.py", env["APP_PORT"]],
                       cwd=ROOT/"scripts", env=env, check=True)
        stage = "platform-smoke"
        subprocess.run([sys.executable, "platform-smoke.py", env["APP_PORT"]],
                       cwd=ROOT/"scripts", env=env, check=True)
        stage = "broker health"
        compose("exec","-T","broker","rabbitmq-diagnostics","-q","ping")
        stage = "search index"
        count_index = compose("exec","-T","search","curl","-fsS",
                              "http://localhost:9200/campus-items/_count", capture=True)
        assert json.loads(count_index)["count"] > 0
        def sql_value(query):
            return compose("exec","-T","mysql","sh","-ec",
                           'MYSQL_PWD=$MYSQL_PASSWORD mysql -ucampus -N campus_trade -e "' + query + '"',
                           capture=True).strip()
        stage = "migration and storage"
        assert int(sql_value("SELECT COUNT(*) FROM flyway_schema_history WHERE success=1")) >= 5
        assert int(sql_value("SELECT COUNT(*) FROM avatar WHERE LEFT(content,4)=0x6F626A3A")) > 0
        print("PASS queue, MinIO reference, Elasticsearch index, Flyway history")
        stage = "redis script and cache"
        with urlopen("http://127.0.0.1:" + env["APP_PORT"] + "/api/items/hot", timeout=10) as response:
            assert response.status == 200
        assert 'cmdstat_eval' in redis("info commandstats")
        assert redis("ping") == "PONG"
        assert int(redis("ttl ct:v1:hot")) > 0
        print("PASS Redis contains a live product cache entry")
        sql = 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -ucampus -N campus_trade -e "SELECT COUNT(*) FROM trade_order"'
        count = compose("exec", "-T", "mysql", "sh", "-ec", sql, capture=True)
        assert int(count) >= 7
        stage = "app restart"
        compose("restart", "app")
        compose("up", "--wait", "--wait-timeout", "180", "--no-build")
        assert compose("exec", "-T", "mysql", "sh", "-ec", sql, capture=True) == count
        with urlopen("http://127.0.0.1:" + env["APP_PORT"] + "/api/items", timeout=10) as response:
            assert json.load(response)["data"]["total"] >= 1
        print("PASS app restart, readiness and MySQL order count", count.strip())
    except Exception:
        print("::error::Integration stage failed - "+stage, flush=True)
        compose("ps","-a")
        raise
    finally:
        # 只回收这个随机项目生成的容器、镜像、网络和数据库卷。
        compose("down", "--volumes", "--rmi", "local")
