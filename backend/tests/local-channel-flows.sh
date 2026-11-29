#!/bin/sh
# 在 pure-java.sh 的一次性 API 容器内使用独立配置，回调只发送到环回地址。
set -eu
umask 077
settings=$(mktemp --suffix=.properties)
trap 'rm -f "$settings"' EXIT
cat "$JOKER_CONFIG" > "$settings"
cat >>"$settings" <<EOF

payChannel=qilin
qilin.postUrl=http://127.0.0.1/local-checkout
qilin.uid=local-test
qilin.Token=$(cat /proc/sys/kernel/random/uuid)
qilin.notify_url=http://127.0.0.1/
qilin.return_url=http://127.0.0.1/
EOF
JOKER_CONFIG="$settings" java -Xms48m -Xmx384m -Dloader.path=/tmp/room-classes -Dloader.main=ChannelFlowsCheck \
    -cp /srv/joker/joker-api.jar org.springframework.boot.loader.launch.PropertiesLauncher
