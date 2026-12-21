"""独立的试用部署演练。--config-only 只需 Compose CLI，不连接云端或读取 .env.prod。"""
import json
import os
from pathlib import Path
import runpy
import secrets
import socket
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
os.chdir(ROOT)
os.environ["NO_PROXY"] = "127.0.0.1,localhost"
project = "ctdrill" + secrets.token_hex(8)
env = {k: v for k, v in os.environ.items() if not k.startswith(("TRADE_", "COMPOSE_"))}
init = runpy.run_path("scripts/init-prod.py")
for key in (*init["KEYS"], "REGISTRATION_CODE", "APP_PORT"):
    env.pop(key, None)
env["CT_DRILL"] = project


def dc(*args, capture=False):
    return subprocess.run(["docker", "compose", "-p", project, "--env-file", str(config),
                           "-f", "compose.yaml", "-f", "compose.prod.yaml", *args],
                          env=env, check=True, text=True, stdout=subprocess.PIPE if capture else None).stdout


def prod(*args):
    return subprocess.check_output(["bash", "scripts/prod.sh", *args], env=env, text=True).strip()


def drill():
    from pilot_smoke import check
    creds, token = check(port, code)
    from smoke import call
    backup = prod("backup")
    assert prod("restore-test", backup).split() == ["3", "1", "1"]
    dc("down")
    dc("up", "-d", "--no-build", "--wait", "--wait-timeout", "300")
    assert call("/auth/login", body=creds)["token"]
    assert call("/orders", token)["total"] == 1
    print("PASS backup, isolated restore and persistent volume after recreation", flush=True)


Path("tmp").mkdir(exist_ok=True)
with tempfile.TemporaryDirectory(dir="tmp") as temp:
    config = Path(temp).resolve() / ".env.prod"
    init["initialize"](config)
    try:
        init["initialize"](config)
        raise AssertionError("Secrets overwritten")
    except FileExistsError:
        pass
    code = dict(line.split("=", 1) for line in config.read_text().splitlines())["REGISTRATION_CODE"]
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = str(sock.getsockname()[1])
    with config.open("a") as f:
        f.write("APP_PORT=" + port + "\n")
    services = json.loads(dc("config", "--format", "json", capture=True))["services"]
    assert all(s["logging"]["options"]["max-size"] == "10m" for s in services.values())
    assert all(s["restart"] == "unless-stopped" for s in services.values())
    assert not services["redis"].get("ports") and not services["mysql"].get("ports")
    assert services["mysql"]["image"] == "mysql:8.4"
    app = services["app"]
    assert app["environment"]["REGISTRATION_CODE"] == code
    assert app["image"] == project + "-app:live"
    assert app["environment"]["SPRING_PROFILES_ACTIVE"] == "mysql,prod"
    assert [(p["host_ip"], str(p["published"])) for p in app["ports"]] == [("127.0.0.1", port)]
    print("PASS isolated Compose config, secrets, ports and restart policies", flush=True)
    if "--config-only" in sys.argv:
        sys.exit(0)
    state = ROOT / "tmp" / project
    state.mkdir()
    config = config.rename(state / ".env.prod")
    try:
        prod("check")
        subprocess.run(["bash", "scripts/prod.sh", "up"], env=env, check=True)
        drill()
    finally:
        dc("down", "--volumes")
        config.unlink()
        for file in (state / "backups").glob("*.sql.gz"):
            file.unlink()
