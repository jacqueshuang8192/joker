#!/usr/bin/env bash
# 使用新建的隔离 MySQL 容器与临时卷，不接触正在运行的游戏业务库。
set -euo pipefail
repo=$(cd "$(dirname "$0")/../.." && pwd)
api=${API_IMAGE:-${PREFIX:?}-api:${TAG:?}}
database=${MYSQL_IMAGE:-mysql:5.7.44}
classes=${MAINTENANCE_TEST_CLASSES:-$repo/backend/api/target/test-classes}
project="joker-maintenance-check-$$"
MAINTENANCE_TEST_PASSWORD=$(python3 -c 'import secrets;print(secrets.token_hex(18))')
MYSQL_ROOT_PASSWORD=$(python3 -c 'import secrets;print(secrets.token_hex(18))')
export MAINTENANCE_TEST_PASSWORD MYSQL_ROOT_PASSWORD
export MYSQL_PASSWORD=$MAINTENANCE_TEST_PASSWORD
cleanup(){
  docker rm -fv "$project-db" >/dev/null 2>&1 || true
  docker network rm "$project" >/dev/null 2>&1 || true
}
docker network create --internal "$project" >/dev/null
trap cleanup EXIT
docker run -d --platform linux/amd64 --name "$project-db" --network "$project" --network-alias db \
  -e MYSQL_ROOT_PASSWORD -e MYSQL_PASSWORD -e MYSQL_DATABASE=joker_maintenance_check -e MYSQL_USER=maintenance_test "$database" >/dev/null
for ((i=0;i<100;i++)); do
  if docker exec "$project-db" sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql --protocol=tcp -u maintenance_test -e "select 1" joker_maintenance_check >/dev/null' 2>/dev/null; then break; fi
  sleep 1
done
docker run --rm --platform linux/amd64 --network "$project" -e MAINTENANCE_TEST_PASSWORD \
  -v "$classes:/test-classes:ro" --entrypoint java "$api" \
  -Dloader.path=/test-classes -Dloader.main=com.j.joker.operations.MaintenanceCheck \
  -cp /srv/joker/joker-api.jar org.springframework.boot.loader.launch.PropertiesLauncher
