#!/bin/sh
# sandbox-runner entrypoint.
#
# 호스트의 /var/run/docker.sock 이 컨테이너 안에서 어떤 GID 로 보이는지는
# 환경마다 다르다 (Linux: docker 그룹 GID, Docker Desktop/WSL2: 보통 0).
# 시작 시점에 실제 소켓의 GID 를 읽어 runner 유저에게 그 그룹 권한을 부여한 뒤
# gosu 로 runner 로 강등 실행한다.
set -eu

SOCK=/var/run/docker.sock

if [ -S "$SOCK" ]; then
    SOCK_GID=$(stat -c '%g' "$SOCK")
    if [ "$SOCK_GID" = "0" ]; then
        # 소켓이 root 그룹 소유 (Docker Desktop on Windows 기본). runner 를 root 그룹에 추가.
        usermod -aG root runner
    else
        # 동일 GID 그룹이 이미 있으면(예: 정적 docker-host=999) 그대로 사용, 없으면 새로 만든다.
        if ! getent group "$SOCK_GID" >/dev/null 2>&1; then
            groupadd -g "$SOCK_GID" dockersock
        fi
        GROUP_NAME=$(getent group "$SOCK_GID" | cut -d: -f1)
        usermod -aG "$GROUP_NAME" runner
    fi
fi

exec gosu runner "$@"
