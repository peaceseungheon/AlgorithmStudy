# Sandbox runner 서비스 (FastAPI). Docker socket 마운트로 사용자 코드 컨테이너 실행.
FROM python:3.12-slim AS runner

# gosu: entrypoint 에서 root → runner 강등 실행에 사용.
# passwd: usermod/groupadd 가 필요 (slim 에는 없음).
RUN apt-get update \
    && apt-get install -y --no-install-recommends gosu passwd \
    && rm -rf /var/lib/apt/lists/*

# docker CLI는 사용하지 않고 SDK만 사용 (docker SDK가 Docker socket 으로 통신).
RUN pip install --no-cache-dir \
        "fastapi==0.115.0" \
        "uvicorn[standard]==0.30.6" \
        "docker==7.1.0" \
        "pydantic==2.9.2"

# runner 유저 생성. 소켓 그룹은 entrypoint 가 런타임에 동적으로 부여한다.
RUN useradd -m -u 1000 -s /bin/bash runner

WORKDIR /app
COPY --chown=runner:runner main.py executor.py languages.py models.py /app/
COPY entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh

ENV PYTHONUNBUFFERED=1 \
    SANDBOX_MAX_CONCURRENT=1 \
    SANDBOX_DEFAULT_TIME_LIMIT_MS=2000 \
    SANDBOX_DEFAULT_MEM_KB=262144 \
    SANDBOX_OUTPUT_LIMIT_BYTES=65536 \
    SANDBOX_JUDGE_VERSION=sandbox-runner-1.0.0+py3.12

EXPOSE 8081

# entrypoint 가 root 로 시작해 docker.sock GID 감지 후 runner 로 강등.
ENTRYPOINT ["/entrypoint.sh"]
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8081", "--workers", "1"]
