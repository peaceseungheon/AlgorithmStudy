"""FastAPI 진입점.

- POST /execute : 사용자 코드 격리 실행 + 채점
- GET  /health  : 데몬 ping + 이미지 존재 확인
- 동시 실행은 SANDBOX_MAX_CONCURRENT(env, 기본 1)로 제한, 초과는 429 + Retry-After
"""

from __future__ import annotations

import asyncio
import logging
import os
import uuid
from datetime import datetime, timezone

from fastapi import FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import ValidationError

from executor import DockerUnavailable, ImageMissing, SandboxExecutor
from models import ErrorBody, ErrorResponse, ExecuteRequest, JudgeResult

logging.basicConfig(
    level=os.environ.get("LOG_LEVEL", "INFO"),
    format='{"ts":"%(asctime)s","lvl":"%(levelname)s","logger":"%(name)s","msg":"%(message)s"}',
)
log = logging.getLogger("sandbox-runner")

MAX_CONCURRENT = int(os.environ.get("SANDBOX_MAX_CONCURRENT", "1"))

app = FastAPI(title="algostudy-sandbox-runner", version="1.0.0")
executor = SandboxExecutor()
semaphore = asyncio.Semaphore(MAX_CONCURRENT)
in_flight = 0


@app.middleware("http")
async def attach_request_id(request: Request, call_next):
    rid = request.headers.get("x-request-id") or f"req-{uuid.uuid4().hex[:12]}"
    request.state.request_id = rid
    response = await call_next(request)
    response.headers["X-Request-Id"] = rid
    return response


@app.exception_handler(RequestValidationError)
async def _validation_handler(request: Request, exc: RequestValidationError):
    rid = getattr(request.state, "request_id", "req-unknown")
    return JSONResponse(
        status_code=400,
        content=ErrorResponse(
            error=ErrorBody(
                code="INVALID_PAYLOAD",
                message="request body validation failed",
                details={"errors": exc.errors()},
            ),
            request_id=rid,
            occurred_at=datetime.now(timezone.utc),
        ).model_dump(mode="json"),
    )


@app.exception_handler(ValidationError)
async def _pydantic_handler(request: Request, exc: ValidationError):
    rid = getattr(request.state, "request_id", "req-unknown")
    return JSONResponse(
        status_code=400,
        content=ErrorResponse(
            error=ErrorBody(code="INVALID_PAYLOAD", message=str(exc), details=None),
            request_id=rid,
            occurred_at=datetime.now(timezone.utc),
        ).model_dump(mode="json"),
    )


@app.post("/execute", response_model=JudgeResult, response_model_exclude_none=False)
async def execute(req: ExecuteRequest, request: Request) -> JudgeResult:
    global in_flight
    rid = request.state.request_id

    if semaphore.locked() and in_flight >= MAX_CONCURRENT:
        return JSONResponse(
            status_code=429,
            headers={"Retry-After": "1"},
            content=ErrorResponse(
                error=ErrorBody(
                    code="CAPACITY_EXCEEDED",
                    message="sandbox at max concurrency",
                    details={"max_concurrent": MAX_CONCURRENT},
                ),
                request_id=rid,
                occurred_at=datetime.now(timezone.utc),
            ).model_dump(mode="json"),
        )

    async with semaphore:
        in_flight += 1
        try:
            log.info("execute start attempt_id=%s lang=%s cases=%d rid=%s",
                     req.attempt_id, req.language, len(req.test_cases), rid)
            # 실행은 동기 IO 위주이므로 thread pool 로 오프로드.
            result = await asyncio.to_thread(executor.execute, req)
            log.info("execute done attempt_id=%s status=%s passed=%d/%d max_rt=%dms rid=%s",
                     req.attempt_id, result.status, result.passed_count,
                     result.total_count, result.max_runtime_ms, rid)
            return result
        except ImageMissing as e:
            log.error("image missing: %s rid=%s", e.image, rid)
            return JSONResponse(
                status_code=503,
                content=ErrorResponse(
                    error=ErrorBody(
                        code="IMAGE_MISSING",
                        message=f"image not found: {e.image}",
                        details={"image": e.image},
                    ),
                    request_id=rid,
                    occurred_at=datetime.now(timezone.utc),
                ).model_dump(mode="json"),
            )
        except DockerUnavailable as e:
            log.exception("docker unavailable rid=%s", rid)
            return JSONResponse(
                status_code=503,
                content=ErrorResponse(
                    error=ErrorBody(code="DOCKER_UNAVAILABLE", message=str(e)),
                    request_id=rid,
                    occurred_at=datetime.now(timezone.utc),
                ).model_dump(mode="json"),
            )
        except KeyError as e:
            return JSONResponse(
                status_code=400,
                content=ErrorResponse(
                    error=ErrorBody(
                        code="UNSUPPORTED_LANGUAGE",
                        message=f"language not supported: {e.args[0]}",
                    ),
                    request_id=rid,
                    occurred_at=datetime.now(timezone.utc),
                ).model_dump(mode="json"),
            )
        except Exception as e:
            log.exception("internal error rid=%s", rid)
            return JSONResponse(
                status_code=500,
                content=ErrorResponse(
                    error=ErrorBody(code="INTERNAL_ERROR", message=str(e)),
                    request_id=rid,
                    occurred_at=datetime.now(timezone.utc),
                ).model_dump(mode="json"),
            )
        finally:
            in_flight -= 1


@app.get("/health")
async def health() -> dict:
    h = executor.health()
    h["concurrent_in_flight"] = in_flight
    h["max_concurrent"] = MAX_CONCURRENT
    return h
