# Sandbox runner 서비스 (FastAPI). Docker socket 마운트로 사용자 코드 컨테이너 실행.
FROM python:3.12-slim AS runner

# docker CLI는 사용하지 않고 SDK만 사용 (docker SDK가 Docker socket 으로 통신).
# 의존성: fastapi, uvicorn, docker, pydantic v2
RUN pip install --no-cache-dir \
        "fastapi==0.115.0" \
        "uvicorn[standard]==0.30.6" \
        "docker==7.1.0" \
        "pydantic==2.9.2"

# docker 그룹은 호스트의 docker 그룹 GID와 일치시켜야 socket 접근 가능.
# compose 측에서 group_add: ["${DOCKER_GID:-999}"] 로 주입.
RUN groupadd -g 999 docker-host || true \
    && useradd -m -u 1000 -G docker-host -s /bin/bash runner

USER runner
WORKDIR /app
COPY --chown=runner:runner main.py executor.py languages.py models.py /app/

ENV PYTHONUNBUFFERED=1 \
    SANDBOX_MAX_CONCURRENT=1 \
    SANDBOX_DEFAULT_TIME_LIMIT_MS=2000 \
    SANDBOX_DEFAULT_MEM_KB=262144 \
    SANDBOX_OUTPUT_LIMIT_BYTES=65536 \
    SANDBOX_JUDGE_VERSION=sandbox-runner-1.0.0+py3.12

EXPOSE 8081

CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8081", "--workers", "1"]
