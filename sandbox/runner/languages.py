"""언어별 실행 환경 매핑.

새 언어 추가 시 LANGUAGES dict에 항목 1개를 추가하고, sandbox/Dockerfile.<lang> 을 작성한다.
"""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class LanguageSpec:
    name: str
    image: str
    source_filename: str
    # 컴파일 + 실행을 한 컨테이너에서 처리. shell 1-liner.
    # 컴파일 필요 없는 언어는 compile_required=False, run_cmd만 사용.
    compile_required: bool
    run_cmd: list[str]


LANGUAGES: dict[str, LanguageSpec] = {
    "python": LanguageSpec(
        name="python",
        image="algostudy-sandbox-python:latest",
        source_filename="solution.py",
        compile_required=False,
        run_cmd=["python3", "/sandbox/solution.py"],
    ),
    "javascript": LanguageSpec(
        name="javascript",
        image="algostudy-sandbox-javascript:latest",
        source_filename="solution.js",
        compile_required=False,
        run_cmd=["node", "/sandbox/solution.js"],
    ),
    "java": LanguageSpec(
        name="java",
        image="algostudy-sandbox-java:latest",
        source_filename="Solution.java",
        # 컴파일과 실행을 한 sh 호출에 묶음 (MVP 단순화).
        # 컴파일 실패는 javac 비-0 exit -> stderr로 식별.
        compile_required=True,
        run_cmd=[
            "sh",
            "-c",
            "javac -d /sandbox /sandbox/Solution.java && java -cp /sandbox Solution",
        ],
    ),
}


def get_language_spec(language: str) -> LanguageSpec:
    spec = LANGUAGES.get(language)
    if spec is None:
        raise KeyError(language)
    return spec
