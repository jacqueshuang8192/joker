#!/usr/bin/env bash
# 使用独立网络和空 MySQL 5.7 容器演练已上线的 V21 数据升级。没有宿主端口或外部数据库参数。
set -euo pipefail
repo=$(cd "$(dirname "$0")/../.." && pwd)
image="${PREFIX:?请指定已经构建的镜像前缀}-api:${TAG:?请指定镜像标签}"
network="joker-upgrade-$$-$RANDOM"
db_container=
export MYSQL_PASSWORD=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
docker network create --internal "$network" >/dev/null
cleanup() {
    if [[ -n $db_container ]]; then docker stop -t 2 "$db_container" >/dev/null; fi
    docker network rm "$network" >/dev/null
}
trap cleanup EXIT
db_container=$(docker run --rm -d --platform linux/amd64 --network "$network" --network-alias upgrade-mysql \
    -e MYSQL_DATABASE=joker_upgrade -e MYSQL_USER=joker_upgrade -e MYSQL_PASSWORD -e MYSQL_RANDOM_ROOT_PASSWORD=yes mysql:5.7.44)
mysql_ready() {
    docker exec "$db_container" sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -h127.0.0.1 -u"$MYSQL_USER" "$MYSQL_DATABASE" -Nse "SELECT 1"' >/dev/null 2>&1
}
for ((attempt=0; attempt<60; attempt++)); do
    if mysql_ready; then break; fi
    sleep 2
done
if ! mysql_ready; then echo "临时 MySQL 未就绪" >&2; exit 1; fi
docker run --rm --platform linux/amd64 --network "$network" --entrypoint java -e MYSQL_PASSWORD \
    -v "$repo/backend/api/target/test-classes:/tmp/upgrade-check:ro" "$image" \
    -Dloader.path=/tmp/upgrade-check -Dloader.main=FlywayUpgradeCheck \
    -cp /srv/joker/joker-api.jar org.springframework.boot.loader.launch.PropertiesLauncher
