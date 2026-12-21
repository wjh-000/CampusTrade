#!/bin/sh
set -eu
umask 077
# 不把密钥写入启动参数或镜像。数据库必须在真实的挂载点下。
: "${DB_PASSWORD:?Missing DB_PASSWORD}"
: "${ADMIN_PASSWORD:?Missing ADMIN_PASSWORD}"
: "${JWT_SECRET:?Missing JWT_SECRET}"
: "${REGISTRATION_CODE:?Missing REGISTRATION_CODE}"
if [ "${RAILWAY_VOLUME_MOUNT_PATH:-}" != /data ] || ! mountpoint -q /data; then
  echo 'Attach a persistent volume at /data before starting CampusTrade.' >&2
  exit 1
fi
# 只在初始化子目录时使用 root，Java 进程固定以普通用户运行。
install -d -m 700 -o 10001 -g 10001 /data/campustrade
exec setpriv --reuid=10001 --regid=10001 --clear-groups --no-new-privs \
  java -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -Xms48m -Xmx180m -Xss512k \
  -XX:MaxDirectMemorySize=24m -XX:ReservedCodeCacheSize=40m \
  -XX:+ExitOnOutOfMemoryError -jar /app/app.jar --spring.profiles.active=railway
