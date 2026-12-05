#!/bin/sh
set -eu

# 兼容宿主机 bind mount：启动时修正数据与录制目录权限，再降权运行应用。
# 如果容器本身以非 root 用户启动，则跳过这一步直接执行命令。
if [ "$(id -u)" = "0" ]; then
    data_dir="$(dirname "${DATA_FILE:-/app/data/live-record.json}")"
    record_dir="${RECORD_DIR:-/app/data/records}"
    mkdir -p "$data_dir" "$record_dir"

    if ! chown -R app:app "$data_dir" 2>/dev/null; then
        echo "[entrypoint] 警告: 无法修改数据目录权限: $data_dir" >&2
    fi
    if [ "$record_dir" != "$data_dir" ] && ! chown -R app:app "$record_dir" 2>/dev/null; then
        echo "[entrypoint] 警告: 无法修改录制目录权限: $record_dir" >&2
    fi

    exec gosu app "$@"
fi

exec "$@"
