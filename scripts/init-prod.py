"""生成独立试用环境密钥。只允许新建，不打印值，不覆盖已部署的密码。"""
import os
from pathlib import Path
import secrets

KEYS = ("DB_PASSWORD", "MYSQL_ROOT_PASSWORD", "REDIS_PASSWORD", "ADMIN_PASSWORD", "JWT_SECRET")


def initialize(path):
    values = {key: secrets.token_hex(32) for key in KEYS}
    values["REGISTRATION_CODE"] = secrets.token_urlsafe(18)
    with os.fdopen(os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "w", encoding="ascii") as f:
        for key, value in values.items():
            f.write(f"{key}={value}\n")


if __name__ == "__main__":
    initialize(Path(__file__).resolve().parents[1] / ".env.prod")
    print("Created .env.prod. Keep it private.")
