"""离线核对接单期限、扫描间隔和每轮批量。只解析 Compose，不启动服务或读取项目 .env。"""
import json
import os
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory

EXPIRY = "TRADE_EXPIRE_MINUTES"
SCAN = "TRADE_SCAN_MS"
BATCH = "TRADE_EXPIRY_BATCH_SIZE"
KEYS = (EXPIRY, SCAN, BATCH)
ROOT = Path(__file__).resolve().parents[1]


def resolve(directory: Path, file_values: dict[str, str], shell_values: dict[str, str]) -> dict[str, str]:
    # 复制 Compose 文件到临时目录后，只提供测试用配置，避免带入开发机的部署参数。
    env = {k: v for k, v in os.environ.items() if k not in (*KEYS, "APP_PORT") and not k.startswith("COMPOSE_")}
    for name in ("MYSQL_ROOT_PASSWORD", "DB_PASSWORD", "REDIS_PASSWORD", "JWT_SECRET", "ADMIN_PASSWORD"):
        env[name] = "test-placeholder"
    env.update(shell_values)
    lines = "".join(f"{key}={value}\n" for key, value in file_values.items())
    (directory / ".env").write_text(lines, encoding="utf-8")
    raw = subprocess.check_output(
        ["docker", "compose", "-p", "campustrade-check", "-f", "compose.yaml", "config", "--format", "json"],
        cwd=directory, env=env, timeout=30,
    )
    services = json.loads(raw)["services"]
    for name in ("mysql", "redis"):
        if any(key in services[name]["environment"] for key in KEYS):
            raise AssertionError(f"{name} 不应收到超时订单配置")
    app = services["app"]["environment"]
    # Compose 可用 null 表示未设置。空字符串则必须保留，让应用负责校验。
    return {key: app[key] for key in KEYS if app.get(key) is not None}


if __name__ == "__main__":
    # 每行依次为临时 .env、终端变量、最终传给应用的超时订单配置。
    cases = [
        ({}, {}, {}),
        ({EXPIRY: "1", SCAN: "5000"}, {SCAN: "1000"}, {EXPIRY: "1", SCAN: "1000"}),
        ({EXPIRY: "1", SCAN: "1500"}, {EXPIRY: "7"}, {EXPIRY: "7", SCAN: "1500"}),
        # 终端只覆盖同名设置，另外两项仍来自文件。
        ({EXPIRY: "1", SCAN: "7000", BATCH: "5"}, {BATCH: "2"}, {EXPIRY: "1", SCAN: "7000", BATCH: "2"}),
        ({EXPIRY: "1", SCAN: "5000", BATCH: "2"}, {SCAN: "7000"}, {EXPIRY: "1", SCAN: "7000", BATCH: "2"}),
        ({EXPIRY: "7", SCAN: "7000", BATCH: "2"}, {EXPIRY: "1"}, {EXPIRY: "1", SCAN: "7000", BATCH: "2"}),
        # 越界值应原样传递，由应用启动校验统一拒绝。
        ({BATCH: "1001"}, {}, {BATCH: "1001"}),
    ]
    for key, file, shell, override in [
        (EXPIRY, "5", "7", "1"),
        (SCAN, "5000", "7000", "1000"),
        (BATCH, "1", "1000", "2"),
    ]:
        cases.extend([
            ({key: file}, {}, {key: file}),
            ({}, {key: shell}, {key: shell}),
            ({key: file}, {key: override}, {key: override}),
            ({}, {key: "0"}, {key: "0"}),
            ({key: "-1"}, {}, {key: "-1"}),
            ({key: ""}, {}, {key: ""}),
        ])
    with TemporaryDirectory() as temp:
        work = Path(temp)
        (work / "compose.yaml").write_bytes((ROOT / "compose.yaml").read_bytes())
        for index, (file_values, shell_values, expected) in enumerate(cases, start=1):
            actual = resolve(work, file_values, shell_values)
            if actual != expected:
                raise AssertionError(f"用例 {index} 期望 {expected!r}，实际 {actual!r}")
    print(f"PASS {len(cases)} Compose order expiry checks")
