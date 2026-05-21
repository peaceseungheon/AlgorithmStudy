#!/usr/bin/env bash
# 언어별 sandbox 이미지 사전 빌드.
# CI 또는 운영 첫 배포 시 1회 실행. 매 채점마다 빌드 금지.
set -euo pipefail

cd "$(dirname "$0")/.."

docker build -t algostudy-sandbox-python:latest     -f Dockerfile.python     .
docker build -t algostudy-sandbox-java:latest       -f Dockerfile.java       .
docker build -t algostudy-sandbox-javascript:latest -f Dockerfile.javascript .

echo "[ok] sandbox images built:"
docker images "algostudy-sandbox-*"
