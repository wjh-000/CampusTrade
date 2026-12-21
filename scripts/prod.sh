#!/usr/bin/env bash
# 单机三容器试用。只认独立配置文件，避免误用开发密码和开发数据卷。
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
project=campustradeprod
config=.env.prod
state=.prod-state
if [[ -n ${CT_DRILL:-} ]]; then
    [[ $CT_DRILL =~ ^ctdrill[a-f0-9]{16}$ ]] || exit 2
    project=$CT_DRILL
    state=tmp/$project
    config=$state/.env.prod
fi
unset DB_PASSWORD MYSQL_ROOT_PASSWORD REDIS_PASSWORD JWT_SECRET ADMIN_PASSWORD REGISTRATION_CODE APP_PORT
unset TRADE_EXPIRE_MINUTES TRADE_SCAN_MS TRADE_EXPIRY_BATCH_SIZE COMPOSE_PROFILES
mkdir -p "$state/backups"
exec 9>"$state/lock"
flock -n 9 || { echo "Another operation is running" >&2; exit 1; }
dc() {
    docker compose -p "$project" --env-file "$config" -f compose.yaml -f compose.prod.yaml "$@"
}
backup() {
    local dest tmp
    dest="$state/backups/$(date -u +%Y%m%d-%H%M%S)-$RANDOM.sql.gz"
    tmp="$dest.part"
    # pipefail 防止导出失败却留下一个看似完整的 gzip 文件。
    if dc exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump -ucampus \
        --no-tablespaces --single-transaction --quick --hex-blob --set-gtid-purged=OFF campus_trade' \
        | gzip > "$tmp" && gzip -t "$tmp"; then
        mv "$tmp" "$dest"
        echo "$dest"
    else
        rm -f -- "$tmp"
        return 1
    fi
}
start() {
    dc up -d --no-build --wait --wait-timeout 300
}
case ${1:-} in
    check) dc config --quiet ;;
    up) dc build app; start ;;
    status) dc ps ;;
    backup) backup ;;
    restore-test)
        # 使用无网络、全新临时 MySQL 实例。绝不向在线库回写。
        file=${2:?provide a .sql.gz backup}
        gzip -t "$file"
        id=$(docker run -d --network none -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=campus_trade mysql:8.4)
        trap 'docker rm -fv "$id" >/dev/null' EXIT
        for ((i=0;i<90;i++)); do
            if docker exec "$id" mysql -h127.0.0.1 -uroot campus_trade -e "SELECT 1" >/dev/null 2>&1; then break; fi
            sleep 2
        done
        gzip -dc "$file" | docker exec -i "$id" mysql -uroot campus_trade
        docker exec "$id" mysql -uroot -N campus_trade -e \
            "SELECT (SELECT COUNT(*) FROM account), (SELECT COUNT(*) FROM item), (SELECT COUNT(*) FROM trade_order);"
        ;;
    update)
        # 只从固定仓库、已通过全套验收的 main 提交更新。迁移和部署配置变更需要人工审核。
        [[ $(git branch --show-current) == main && -z $(git status --porcelain) ]] || exit 1
        git fetch --quiet --no-tags https://github.com/wjh-000/CampusTrade.git refs/heads/main
        next=$(git rev-parse FETCH_HEAD)
        [[ $(git rev-parse HEAD) != "$next" ]] || exit 0
        git merge-base --is-ancestor HEAD "$next"
        git diff --quiet HEAD "$next" -- src/main/resources/db ops scripts/prod.sh scripts/check-release.py .github/workflows compose.yaml compose.prod.yaml Dockerfile || {
            echo "Database or deployment changes need manual review" >&2; exit 1;
        }
        python3 scripts/check-release.py "$next"
        # 先在独立目录构建，失败时不打断旧版运行。
        dir=$(mktemp -d)
        trap 'rm -rf -- "$dir"' EXIT
        git archive "$next" | tar -x -C "$dir"
        docker build -t "$project-app:candidate" "$dir"
        backup
        docker tag "$project-app:live" "$project-app:previous"
        docker tag "$project-app:candidate" "$project-app:live"
        if start; then
            git merge --ff-only "$next"
        else
            docker tag "$project-app:previous" "$project-app:live"
            start
            echo "Reverted to previous image" >&2
            exit 1
        fi
        ;;
    *) echo "Usage: bash scripts/prod.sh check|up|status|backup|restore-test FILE|update" >&2; exit 2 ;;
esac
