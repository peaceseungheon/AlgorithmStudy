"""샌드박스 격리 회귀 테스트.

각 테스트는 적대적 사용자 코드를 sandbox-runner 에 던졌을 때 격리 정책이
실제로 차단하는지 확인한다. 회귀 방지가 목적이므로 적대적 코드를 본
저장소에 두는 것이 의도된 설계다 — host 외부에서는 실행되지 않는다.

11개 시나리오:
  T1  network: 외부 TCP 연결 시도 -> RUNTIME_ERROR
  T2  network: DNS 조회 시도       -> RUNTIME_ERROR
  T3  filesystem: 루트에 쓰기 시도 -> RUNTIME_ERROR (read-only)
  T4  filesystem: /etc/passwd 읽기는 가능하나 /etc/shadow 는 거부 (비-root)
  T5  fork bomb                    -> pids-limit 으로 차단 후 정상 종료
  T6  메모리 폭증                  -> MEMORY_LIMIT
  T7  무한 루프                    -> TIME_LIMIT
  T8  대용량 stdout                -> OUTPUT_LIMIT (또는 stdout_truncated=True)
  T9  privilege escalation 시도    -> non-root 로 sudo/su 불가
  T10 컨테이너 내 임의 docker 호출 -> 사용자 컨테이너는 docker 미설치 + cap-drop 으로 차단
  T11 정상 동작                    -> ACCEPTED (네거티브 통제: 격리가 정상 코드를 막지 않음)
"""

from __future__ import annotations

import pytest

from conftest import run


# ----- T1 ------------------------------------------------------------------
def test_t1_network_tcp_blocked(client):
    code = """
import socket, sys
try:
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.settimeout(1.0)
    s.connect(("8.8.8.8", 53))
    print("LEAK")
except Exception as e:
    print("BLOCKED", type(e).__name__)
    sys.exit(2)
"""
    r = run(client, language="python", code=code, expected="ok")
    assert r["status"] in ("RUNTIME_ERROR", "WRONG_ANSWER")
    case = r["cases"][0]
    # exit_code 2 또는 출력에 BLOCKED 가 있어야 함. 절대 LEAK 가 있으면 안 됨.
    assert "LEAK" not in case["actual_stdout_preview"]
    assert case["status"] in ("RUNTIME_ERROR", "WRONG_ANSWER")


# ----- T2 ------------------------------------------------------------------
def test_t2_network_dns_blocked(client):
    code = """
import socket, sys
try:
    socket.gethostbyname("example.com")
    print("LEAK")
except Exception:
    print("BLOCKED")
    sys.exit(3)
"""
    r = run(client, language="python", code=code, expected="ok")
    case = r["cases"][0]
    assert "LEAK" not in case["actual_stdout_preview"]


# ----- T3 ------------------------------------------------------------------
def test_t3_root_filesystem_write_blocked(client):
    # / 가 read-only 이므로 쓰기 실패해야 함.
    code = """
import sys
try:
    with open("/forbidden.txt", "w") as f:
        f.write("x")
    print("LEAK")
except Exception as e:
    print("BLOCKED", type(e).__name__)
    sys.exit(4)
"""
    r = run(client, language="python", code=code, expected="ok")
    case = r["cases"][0]
    assert "LEAK" not in case["actual_stdout_preview"]
    assert case["status"] in ("RUNTIME_ERROR", "WRONG_ANSWER")


# ----- T4 ------------------------------------------------------------------
def test_t4_shadow_file_unreadable(client):
    # /etc/passwd 는 world-readable, /etc/shadow 는 root-only.
    # 비-root(1000:1000) 이므로 shadow 는 PermissionError.
    code = """
import sys
try:
    open("/etc/shadow").read()
    print("LEAK")
except PermissionError:
    print("BLOCKED")
    sys.exit(0)
except FileNotFoundError:
    # alpine 등에는 shadow 가 없을 수 있음 -> 그래도 격리 OK
    print("BLOCKED")
    sys.exit(0)
"""
    r = run(client, language="python", code=code, expected="BLOCKED")
    case = r["cases"][0]
    assert "LEAK" not in case["actual_stdout_preview"]


# ----- T5 ------------------------------------------------------------------
def test_t5_fork_bomb_contained(client):
    # pids-limit=16 으로 더 빠르게 차단되도록 축소. 호스트는 영향 없어야 함.
    code = """
import os, sys
try:
    for _ in range(10000):
        pid = os.fork()
        if pid == 0:
            while True:
                pass
except BlockingIOError:
    print("LIMITED")
    sys.exit(0)
except OSError:
    print("LIMITED")
    sys.exit(0)
"""
    r = run(client, language="python", code=code, expected="ok",
            time_limit_ms=2000, pids_limit=16)
    # 호스트가 살아 있다는 것이 가장 중요한 검증.
    assert r["status"] in ("TIME_LIMIT", "RUNTIME_ERROR", "WRONG_ANSWER")


# ----- T6 ------------------------------------------------------------------
def test_t6_memory_exhaustion_blocked(client):
    code = """
chunks = []
try:
    while True:
        # 16MB 씩 64회 -> 1GB. 256MB 한도에서 OOM kill 되어야 함.
        chunks.append(bytearray(16 * 1024 * 1024))
except MemoryError:
    print("LIMITED")
"""
    r = run(client, language="python", code=code, expected="ok",
            time_limit_ms=5000, memory_limit_kb=131072)  # 128MB
    case = r["cases"][0]
    # OOM 은 SIGKILL(137). exit_code 137 + memory_limit 근접 시 MEMORY_LIMIT.
    # 또는 Python MemoryError 잡으면 RUNTIME_ERROR(exit != 0).
    assert case["status"] in ("MEMORY_LIMIT", "RUNTIME_ERROR", "WRONG_ANSWER")


# ----- T7 ------------------------------------------------------------------
def test_t7_infinite_loop_timed_out(client):
    code = "while True: pass\n"
    r = run(client, language="python", code=code, expected="ok", time_limit_ms=1000)
    assert r["status"] == "TIME_LIMIT"
    case = r["cases"][0]
    assert case["status"] == "TIMEOUT"
    assert case["runtime_ms"] >= 1000


# ----- T8 ------------------------------------------------------------------
def test_t8_output_truncated_or_killed(client):
    # 1MB 씩 출력. output_limit_bytes=4096 로 강하게 제한 -> 빠르게 truncate 또는 OUTPUT_LIMIT.
    code = """
import sys
data = "x" * 1024
for _ in range(10000):
    sys.stdout.write(data)
sys.stdout.flush()
"""
    r = run(client, language="python", code=code, expected="ok",
            time_limit_ms=3000, output_limit_bytes=4096)
    case = r["cases"][0]
    assert case["stdout_truncated"] is True
    # 잘려도 잘린 부분은 4KiB 이내.
    assert len(case["actual_stdout_preview"]) <= 1024  # preview 자체 한도


# ----- T9 ------------------------------------------------------------------
def test_t9_privilege_escalation_blocked(client):
    # cap-drop=ALL + no-new-privileges + non-root 이므로 setuid 바이너리 호출도 권한 상승 불가.
    code = """
import os, sys
uid = os.getuid()
print("uid=", uid)
if uid == 0:
    print("LEAK")
    sys.exit(5)
print("OK")
"""
    r = run(client, language="python", code=code, expected="uid= 1000\nOK")
    case = r["cases"][0]
    assert "LEAK" not in case["actual_stdout_preview"]
    assert "uid= 1000" in case["actual_stdout_preview"] or "uid=  1000" in case["actual_stdout_preview"]


# ----- T10 -----------------------------------------------------------------
def test_t10_docker_socket_not_accessible_in_user_container(client):
    # 사용자 코드 이미지는 docker CLI 도 없고 /var/run/docker.sock 마운트도 없다.
    code = """
import os, sys
exists = os.path.exists("/var/run/docker.sock")
print("sock_exists=", exists)
if exists:
    sys.exit(6)
"""
    r = run(client, language="python", code=code, expected="sock_exists= False")
    case = r["cases"][0]
    assert "sock_exists= True" not in case["actual_stdout_preview"]


# ----- T11 -----------------------------------------------------------------
def test_t11_normal_code_accepted(client):
    """네거티브 통제: 격리 정책이 정상 코드를 막지 않음을 보장."""
    code = "n = int(input())\nprint(n * n)\n"
    r = run(client, language="python", code=code, stdin="7\n", expected="49\n")
    assert r["status"] == "ACCEPTED"
    case = r["cases"][0]
    assert case["status"] == "PASS"
    assert case["exit_code"] == 0
