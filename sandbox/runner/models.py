"""Pydantic 모델. _workspace/05_sandbox_interface.md §2 의 스키마와 1:1."""

from __future__ import annotations

from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


# ---------- Request ----------


class TestCaseRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    index: int = Field(..., ge=0)
    stdin: str = Field(..., max_length=1_048_576)
    expected_stdout: str = Field(..., max_length=1_048_576)
    hidden: bool = False
    weight: int = Field(1, ge=1)
    label: str | None = None


class Limits(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    time_limit_ms: int = Field(2000, ge=100, le=30_000)
    memory_limit_kb: int = Field(262_144, ge=16_384, le=524_288)
    compile_time_limit_ms: int = Field(10_000, ge=1_000, le=30_000)
    output_limit_bytes: int = Field(65_536, ge=1_024, le=1_048_576)
    pids_limit: int = Field(64, ge=8, le=256)


CompareMode = Literal["exact", "trim_trailing_whitespace", "ignore_trailing_newline"]


class Options(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    stop_on_first_failure: bool = False
    compare_mode: CompareMode = "trim_trailing_whitespace"


class ExecuteRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    attempt_id: str
    language: Literal["python", "java", "javascript"]
    code: str = Field(..., max_length=100_000)
    test_cases: list[TestCaseRequest] = Field(..., min_length=1, max_length=200)
    limits: Limits = Field(default_factory=Limits)
    options: Options = Field(default_factory=Options)


# ---------- Response ----------


CaseStatus = Literal[
    "PASS",
    "WRONG_ANSWER",
    "TIMEOUT",
    "MEMORY_LIMIT",
    "RUNTIME_ERROR",
    "OUTPUT_LIMIT",
    "COMPILE_ERROR",
    "SKIPPED",
    "SANDBOX_ERROR",
]

TopStatus = Literal[
    "ACCEPTED",
    "WRONG_ANSWER",
    "TIME_LIMIT",
    "MEMORY_LIMIT",
    "RUNTIME_ERROR",
    "COMPILE_ERROR",
    "SYSTEM_ERROR",
]


class CompileInfo(BaseModel):
    performed: bool
    success: bool
    duration_ms: int
    stderr: str


class CaseResult(BaseModel):
    index: int
    label: str | None
    status: CaseStatus
    runtime_ms: int
    memory_kb: int
    exit_code: int
    stdin_preview: str
    expected_stdout_preview: str
    actual_stdout_preview: str
    stderr_preview: str
    stdout_truncated: bool
    stderr_truncated: bool


class JudgeResult(BaseModel):
    attempt_id: str
    language: str
    judge_version: str
    status: TopStatus
    passed_count: int
    total_count: int
    max_runtime_ms: int
    max_memory_kb: int
    compile: CompileInfo
    cases: list[CaseResult]
    started_at: datetime
    finished_at: datetime


# ---------- Error ----------


class ErrorBody(BaseModel):
    code: str
    message: str
    details: dict | None = None


class ErrorResponse(BaseModel):
    error: ErrorBody
    request_id: str
    occurred_at: datetime


# ---------- Health ----------


class HealthResponse(BaseModel):
    status: Literal["ok", "degraded", "down"]
    docker_ping_ms: int
    concurrent_in_flight: int
    max_concurrent: int
    images: dict[str, str]
    version: str
