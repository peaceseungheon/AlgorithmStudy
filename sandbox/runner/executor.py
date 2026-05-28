"""채점 실행 코어.

- 1 case = 1 container = 1 execution (재사용 금지)
- 모든 컨테이너는 network=none, read-only, cap-drop=ALL, non-root, memory/cpu/pids 제한
- 시간 초과는 docker wait timeout + 명시적 container.kill 양쪽으로 강제
- stdout/stderr 는 output_limit_bytes 까지만 수집, 초과 시 truncate flag
"""

from __future__ import annotations

import io
import logging
import os
import shlex
import tarfile
import time
import uuid
from contextlib import contextmanager
from datetime import datetime, timezone
from typing import Iterator

import docker
from docker.errors import APIError, ContainerError, ImageNotFound, NotFound
from docker.models.containers import Container
from docker.types import Mount

from languages import LanguageSpec, get_language_spec
from models import (
    CaseResult,
    CompileInfo,
    ExecuteRequest,
    JudgeResult,
    Limits,
    TestCaseRequest,
)

log = logging.getLogger(__name__)

PREVIEW_BYTES = 1024
JUDGE_VERSION = os.environ.get("SANDBOX_JUDGE_VERSION", "sandbox-runner-1.0.0+py3.12")


class SandboxError(Exception):
    """sandbox-runner 내부 시스템 오류. 200 응답 SYSTEM_ERROR / 503 매핑은 호출자가 결정."""


class DockerUnavailable(SandboxError):
    pass


class ImageMissing(SandboxError):
    def __init__(self, image: str) -> None:
        super().__init__(image)
        self.image = image


class SandboxExecutor:
    """Docker SDK 기반 채점기.

    호출자는 execute(req) 만 사용. health() 는 데몬 ping + 이미지 존재 확인.
    """

    def __init__(self, client: docker.DockerClient | None = None) -> None:
        self._client = client or docker.from_env()
        self._output_limit = int(os.environ.get("SANDBOX_OUTPUT_LIMIT_BYTES", "65536"))

    # ---------- Public ----------

    def execute(self, req: ExecuteRequest) -> JudgeResult:
        started_at = datetime.now(timezone.utc)
        spec = get_language_spec(req.language)
        self._ensure_image(spec.image)

        compile_info = CompileInfo(performed=False, success=True, duration_ms=0, stderr="")

        case_results: list[CaseResult] = []
        for tc in req.test_cases:
            try:
                cr = self._run_one(req.attempt_id, tc, req.code, spec, req.limits, req.options.compare_mode)
            except DockerUnavailable:
                raise
            except SandboxError as e:
                log.exception("sandbox internal error on case %s", tc.index)
                cr = self._sandbox_error_case(tc, str(e))

            # 컴파일 실패는 첫 케이스에서 감지되고 동일 메시지가 모든 케이스에 반복되므로
            # 첫 발견 시 compile_info 채우고 나머지는 SKIPPED 로 채운다.
            if cr.status == "COMPILE_ERROR" and not compile_info.performed:
                compile_info = CompileInfo(
                    performed=True,
                    success=False,
                    duration_ms=cr.runtime_ms,
                    stderr=cr.stderr_preview,
                )

            case_results.append(cr)

            if cr.status == "COMPILE_ERROR":
                for remaining in req.test_cases[len(case_results):]:
                    case_results.append(self._skipped_case(remaining))
                break

            if req.options.stop_on_first_failure and cr.status != "PASS":
                break

        if spec.compile_required and not compile_info.performed:
            # 컴파일이 통과한 경우. 첫 케이스 runtime 의 일부지만 분리 추정은 어려움.
            compile_info = CompileInfo(performed=True, success=True, duration_ms=0, stderr="")

        finished_at = datetime.now(timezone.utc)
        top_status = self._derive_top_status(compile_info, case_results)
        passed = sum(1 for c in case_results if c.status == "PASS")
        max_rt = max((c.runtime_ms for c in case_results), default=0)
        max_mem = max((c.memory_kb for c in case_results), default=0)

        return JudgeResult(
            attempt_id=req.attempt_id,
            language=req.language,
            judge_version=JUDGE_VERSION,
            status=top_status,
            passed_count=passed,
            total_count=len(case_results),
            max_runtime_ms=max_rt,
            max_memory_kb=max_mem,
            compile=compile_info,
            cases=case_results,
            started_at=started_at,
            finished_at=finished_at,
        )

    def health(self) -> dict:
        t0 = time.monotonic()
        try:
            self._client.ping()
            ping_ms = int((time.monotonic() - t0) * 1000)
        except Exception as e:
            log.warning("docker ping failed: %s", e)
            return {
                "status": "down",
                "docker_ping_ms": -1,
                "images": {},
                "version": JUDGE_VERSION,
            }

        images = {}
        all_ready = True
        for lang, spec in (("python", get_language_spec("python")),
                           ("java", get_language_spec("java")),
                           ("javascript", get_language_spec("javascript"))):
            try:
                self._client.images.get(spec.image)
                images[lang] = "ready"
            except ImageNotFound:
                images[lang] = "missing"
                all_ready = False

        return {
            "status": "ok" if all_ready else "degraded",
            "docker_ping_ms": ping_ms,
            "images": images,
            "version": JUDGE_VERSION,
        }

    # ---------- Internals ----------

    def _ensure_image(self, image: str) -> None:
        try:
            self._client.images.get(image)
        except ImageNotFound as e:
            raise ImageMissing(image) from e
        except APIError as e:
            raise DockerUnavailable(str(e)) from e

    def _run_one(
        self,
        attempt_id: str,
        tc: TestCaseRequest,
        code: str,
        spec: LanguageSpec,
        limits: Limits,
        compare_mode: str,
    ) -> CaseResult:
        container_name = f"judge-{attempt_id}-{tc.index}-{uuid.uuid4().hex[:6]}"
        # 컴파일 언어는 wall clock 에 compile_time 도 포함시켜야 정상 동작
        # (sh -c "javac ... && java ..." 단일 컨테이너).
        wall_limit_s = (limits.time_limit_ms + (limits.compile_time_limit_ms if spec.compile_required else 0)) / 1000.0
        # 시작 오버헤드(컨테이너 부팅) 흡수: +500ms
        wait_timeout_s = wall_limit_s + 0.5

        container: Container | None = None
        start = time.monotonic()
        try:
            container = self._client.containers.create(
                image=spec.image,
                command=spec.run_cmd,
                name=container_name,
                stdin_open=True,
                tty=False,
                detach=True,
                network_mode="none",
                read_only=True,
                # tmpfs is only mounted on container start, so put_archive() before
                # start would hit the read-only rootfs. An anonymous volume is
                # mounted at create-time, so we can inject the source before start
                # and the volume is removed alongside the container (v=True below).
                mounts=[Mount(target="/sandbox", source=None, type="volume", read_only=False)],
                mem_limit=f"{limits.memory_limit_kb}k",
                memswap_limit=f"{limits.memory_limit_kb}k",
                cpu_period=100_000,
                cpu_quota=100_000,  # 1.0 CPU
                pids_limit=limits.pids_limit,
                user="1000:1000",
                cap_drop=["ALL"],
                security_opt=["no-new-privileges:true"],
                ulimits=[
                    docker.types.Ulimit(name="nofile", soft=64, hard=64),
                    # Cap individual file size to 64 MiB so a runaway program
                    # cannot exhaust host disk via the anonymous volume.
                    docker.types.Ulimit(name="fsize", soft=64 * 1024 * 1024, hard=64 * 1024 * 1024),
                ],
                environment={
                    "PYTHONUNBUFFERED": "1",
                    "PYTHONIOENCODING": "utf-8",
                },
            )

            # 사용자 코드를 tmpfs 의 /sandbox 에 tar stream 으로 주입.
            # (read_only fs 라 bind mount 외에는 host->container 파일 전달이 put_archive 뿐.)
            self._inject_source(container, spec.source_filename, code)

            container.start()

            # stdin 주입 후 닫기 (안 닫으면 EOF 안 와서 hang).
            self._send_stdin(container, tc.stdin)

            try:
                exit_info = container.wait(timeout=wait_timeout_s)
                exit_code = exit_info.get("StatusCode", -1)
                timed_out = False
            except Exception:
                # docker wait timeout 발생 시 명시적 kill.
                try:
                    container.kill(signal="SIGKILL")
                except Exception:
                    pass
                exit_code = 137
                timed_out = True

            elapsed_ms = int((time.monotonic() - start) * 1000)

            stdout_bytes, stdout_truncated = self._collect_logs(container, stdout=True)
            stderr_bytes, stderr_truncated = self._collect_logs(container, stdout=False)
            memory_kb = self._collect_memory_peak_kb(container)

            stdout = stdout_bytes.decode("utf-8", errors="replace")
            stderr = stderr_bytes.decode("utf-8", errors="replace")

            status = self._classify(
                timed_out=timed_out,
                exit_code=exit_code,
                stdout=stdout,
                stderr=stderr,
                expected=tc.expected_stdout,
                stdout_truncated=stdout_truncated,
                memory_kb=memory_kb,
                memory_limit_kb=limits.memory_limit_kb,
                compile_required=spec.compile_required,
                compare_mode=compare_mode,
            )

            return CaseResult(
                index=tc.index,
                label=tc.label,
                status=status,
                runtime_ms=elapsed_ms,
                memory_kb=memory_kb,
                exit_code=exit_code,
                stdin_preview=_preview(tc.stdin),
                expected_stdout_preview=_preview(tc.expected_stdout),
                actual_stdout_preview=_preview(stdout),
                stderr_preview=_preview(stderr),
                stdout_truncated=stdout_truncated,
                stderr_truncated=stderr_truncated,
            )
        except (APIError, NotFound) as e:
            raise DockerUnavailable(str(e)) from e
        finally:
            if container is not None:
                try:
                    # v=True removes the anonymous volume mounted at /sandbox.
                    container.remove(force=True, v=True)
                except Exception:
                    pass

    def _inject_source(self, container: Container, filename: str, code: str) -> None:
        """tar stream 으로 /sandbox 안에 소스 파일 1개 주입."""
        data = code.encode("utf-8")
        tar_buf = io.BytesIO()
        with tarfile.open(fileobj=tar_buf, mode="w") as tar:
            info = tarfile.TarInfo(name=filename)
            info.size = len(data)
            info.mode = 0o644
            info.uid = 1000
            info.gid = 1000
            tar.addfile(info, io.BytesIO(data))
        tar_buf.seek(0)
        container.put_archive(path="/sandbox", data=tar_buf.read())

    def _send_stdin(self, container: Container, stdin: str) -> None:
        sock = container.attach_socket(params={"stdin": 1, "stream": 1})
        try:
            raw_sock = sock._sock  # type: ignore[attr-defined]
            if stdin:
                raw_sock.sendall(stdin.encode("utf-8"))
            try:
                raw_sock.shutdown(1)  # SHUT_WR — EOF 신호
            except OSError:
                pass
        finally:
            try:
                sock.close()
            except Exception:
                pass

    def _collect_logs(self, container: Container, stdout: bool) -> tuple[bytes, bool]:
        try:
            stream = container.logs(stdout=stdout, stderr=not stdout, stream=True, follow=False)
        except APIError as e:
            log.warning("logs() failed: %s", e)
            return b"", False
        collected = bytearray()
        truncated = False
        for chunk in stream:
            if not chunk:
                continue
            remaining = self._output_limit - len(collected)
            if remaining <= 0:
                truncated = True
                break
            if len(chunk) > remaining:
                collected.extend(chunk[:remaining])
                truncated = True
                break
            collected.extend(chunk)
        return bytes(collected), truncated

    def _collect_memory_peak_kb(self, container: Container) -> int:
        try:
            stats = container.stats(stream=False)
        except APIError:
            return 0
        # cgroup v2: memory_stats.usage.peak | v1: max_usage
        mem = stats.get("memory_stats", {}) if isinstance(stats, dict) else {}
        peak = (
            mem.get("max_usage")
            or mem.get("stats", {}).get("peak")
            or mem.get("usage")
            or 0
        )
        try:
            return int(peak) // 1024
        except (TypeError, ValueError):
            return 0

    def _classify(
        self,
        *,
        timed_out: bool,
        exit_code: int,
        stdout: str,
        stderr: str,
        expected: str,
        stdout_truncated: bool,
        memory_kb: int,
        memory_limit_kb: int,
        compile_required: bool,
        compare_mode: str,
    ) -> str:
        if timed_out:
            return "TIMEOUT"
        # cgroups OOM kill: exit 137 + 메모리 한도 근접
        if exit_code == 137 and memory_kb >= int(memory_limit_kb * 0.90):
            return "MEMORY_LIMIT"
        if stdout_truncated and exit_code != 0:
            return "OUTPUT_LIMIT"
        if exit_code != 0:
            # 컴파일 단계 실패 식별 (Java sh -c "javac && java"): javac 실패 메시지 패턴
            if compile_required and _looks_like_compile_error(stderr):
                return "COMPILE_ERROR"
            return "RUNTIME_ERROR"
        if _compare(stdout, expected, compare_mode):
            return "PASS"
        return "WRONG_ANSWER"

    def _derive_top_status(self, compile_info: CompileInfo, cases: list[CaseResult]) -> str:
        if compile_info.performed and not compile_info.success:
            return "COMPILE_ERROR"
        if not cases:
            return "SYSTEM_ERROR"
        if all(c.status == "PASS" for c in cases):
            return "ACCEPTED"
        priority = ["SANDBOX_ERROR", "MEMORY_LIMIT", "TIMEOUT", "OUTPUT_LIMIT", "RUNTIME_ERROR", "WRONG_ANSWER"]
        first_bad = next((c for c in cases if c.status != "PASS"), None)
        bad = first_bad.status if first_bad else "WRONG_ANSWER"
        mapping = {
            "SANDBOX_ERROR": "SYSTEM_ERROR",
            "MEMORY_LIMIT": "MEMORY_LIMIT",
            "TIMEOUT": "TIME_LIMIT",
            "OUTPUT_LIMIT": "RUNTIME_ERROR",
            "RUNTIME_ERROR": "RUNTIME_ERROR",
            "WRONG_ANSWER": "WRONG_ANSWER",
            "COMPILE_ERROR": "COMPILE_ERROR",
            "SKIPPED": "RUNTIME_ERROR",
        }
        # 우선순위 적용: 가장 심각한 케이스 1건으로 결정
        for level in priority:
            if any(c.status == level for c in cases):
                return mapping.get(level, "RUNTIME_ERROR")
        return mapping.get(bad, "RUNTIME_ERROR")

    def _sandbox_error_case(self, tc: TestCaseRequest, message: str) -> CaseResult:
        return CaseResult(
            index=tc.index,
            label=tc.label,
            status="SANDBOX_ERROR",
            runtime_ms=0,
            memory_kb=0,
            exit_code=-1,
            stdin_preview=_preview(tc.stdin),
            expected_stdout_preview=_preview(tc.expected_stdout),
            actual_stdout_preview="",
            stderr_preview=_preview(message),
            stdout_truncated=False,
            stderr_truncated=False,
        )

    def _skipped_case(self, tc: TestCaseRequest) -> CaseResult:
        return CaseResult(
            index=tc.index,
            label=tc.label,
            status="SKIPPED",
            runtime_ms=0,
            memory_kb=0,
            exit_code=0,
            stdin_preview=_preview(tc.stdin),
            expected_stdout_preview=_preview(tc.expected_stdout),
            actual_stdout_preview="",
            stderr_preview="",
            stdout_truncated=False,
            stderr_truncated=False,
        )


def _preview(s: str) -> str:
    if len(s) <= PREVIEW_BYTES:
        return s
    return s[:PREVIEW_BYTES]


def _compare(actual: str, expected: str, mode: str) -> bool:
    if mode == "exact":
        return actual == expected
    if mode == "ignore_trailing_newline":
        return actual.rstrip("\n") == expected.rstrip("\n")
    # trim_trailing_whitespace (default): 각 줄 우측 공백 + 마지막 newline 제거
    a = "\n".join(line.rstrip() for line in actual.splitlines()).rstrip("\n")
    e = "\n".join(line.rstrip() for line in expected.splitlines()).rstrip("\n")
    return a == e


def _looks_like_compile_error(stderr: str) -> bool:
    if not stderr:
        return False
    needles = ("error:", "Error:", "cannot find symbol", "class, interface", "javac")
    return any(n in stderr for n in needles)
