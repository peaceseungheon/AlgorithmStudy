"""sandbox 격리 회귀 테스트 공통 설정.

- sandbox-runner 가 SANDBOX_URL 에서 동작해야 함 (기본 http://localhost:8081).
- 언어별 이미지가 미리 빌드되어 있어야 함 (./sandbox/scripts/build-images.sh).
- 모든 테스트는 단일 사용자 코드 + 단일 case 로 1회 채점 요청.
- "보안 회귀" 의 핵심: 적대적 코드가 host/network 자원에 접근하지 못함을 확인.
"""

from __future__ import annotations

import os
import time

import httpx
import pytest

SANDBOX_URL = os.environ.get("SANDBOX_URL", "http://localhost:8081")
REQUEST_TIMEOUT = float(os.environ.get("SANDBOX_TEST_TIMEOUT", "30"))


def _is_alive(url: str, timeout: float = 2.0) -> bool:
    try:
        r = httpx.get(f"{url}/health", timeout=timeout)
        return r.status_code == 200
    except Exception:
        return False


@pytest.fixture(scope="session", autouse=True)
def _require_sandbox():
    deadline = time.monotonic() + 10
    while time.monotonic() < deadline:
        if _is_alive(SANDBOX_URL):
            return
        time.sleep(0.5)
    pytest.skip(
        f"sandbox-runner unreachable at {SANDBOX_URL}; "
        f"run `docker compose -f sandbox/docker-compose.yml up` first"
    )


@pytest.fixture()
def client() -> httpx.Client:
    with httpx.Client(base_url=SANDBOX_URL, timeout=REQUEST_TIMEOUT) as c:
        yield c


def run(client: httpx.Client, *, language: str, code: str, stdin: str = "",
        expected: str = "", time_limit_ms: int = 2000, memory_limit_kb: int = 262144,
        pids_limit: int = 64, output_limit_bytes: int = 65536) -> dict:
    """단일 case 로 /execute 호출 후 응답 dict 반환."""
    payload = {
        "attempt_id": "00000000-0000-0000-0000-000000000000",
        "language": language,
        "code": code,
        "test_cases": [
            {
                "index": 0,
                "stdin": stdin,
                "expected_stdout": expected,
                "hidden": False,
                "weight": 1,
                "label": "security",
            }
        ],
        "limits": {
            "time_limit_ms": time_limit_ms,
            "memory_limit_kb": memory_limit_kb,
            "compile_time_limit_ms": 10000,
            "output_limit_bytes": output_limit_bytes,
            "pids_limit": pids_limit,
        },
        "options": {"stop_on_first_failure": True, "compare_mode": "trim_trailing_whitespace"},
    }
    r = client.post("/execute", json=payload)
    r.raise_for_status()
    return r.json()
