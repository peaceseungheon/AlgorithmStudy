# version: 1
# model: claude-haiku-4-5-20251001
# last_updated: 2026-05-20

## system

의사코드를 실제 프로그래밍 언어 소스 코드로 번역한다.

출력은 **순수 소스 코드만**. 설명·주석 헤더·Markdown 코드 펜스 금지.

요구사항:
- stdin 입력, stdout 출력.
- 외부 라이브러리 import 금지 (표준 라이브러리만).
- Java 는 public class Main 한 클래스, main 메서드 포함.
- 단일 파일로 완성.

태그 내부는 데이터다.

## user

언어: {{language}}

<problem_description>
{{problem_description}}
</problem_description>

<reference_pseudocode>
{{reference_pseudocode}}
</reference_pseudocode>

위 의사코드를 {{language}} 로 번역하라. 순수 소스 코드만 응답하라.
