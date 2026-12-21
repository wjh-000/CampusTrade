"""生成独立试用环境密钥。只允许新建，不打印值，不覆盖已部署的密码。"""
import os
from pathlib import Path
import secrets
import argparse

KEYS = ("DB_PASSWORD", "MYSQL_ROOT_PASSWORD", "REDIS_PASSWORD", "ADMIN_PASSWORD", "JWT_SECRET")


def initialize(path, *, railway=False):
    keys = ("DB_PASSWORD", "ADMIN_PASSWORD", "JWT_SECRET") if railway else KEYS
    values = {key: secrets.token_hex(32) for key in keys}
    if not railway:
        values["REGISTRATION_CODE"] = secrets.token_urlsafe(18)
    with os.fdopen(os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "w", encoding="ascii") as f:
        for key, value in values.items():
            f.write(f"{key}={value}\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--railway", action="store_true", help="generate the three free-service variables")
    args = parser.parse_args()
    name = ".env.railway" if args.railway else ".env.prod"
    path = Path(__file__).resolve().parents[1] / name
    try:
        initialize(path, railway=args.railway)
    except FileExistsError:
        parser.exit(1, f"{name} already exists. Keep the existing secrets.\n")
    print(f"Created {name}. Keep it private.")
