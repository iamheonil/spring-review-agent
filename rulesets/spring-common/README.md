# spring-common (샘플 규칙 세트)

Spring Boot / Spring Framework 프로젝트에서 흔히 쓰는 관례를 이 저장소 작성자가 정리한 **샘플**입니다.
특정 기관이나 회사의 공식 표준이 아닙니다.

팀 표준을 쓰려면 `rulesets/<이름>/` 폴더를 새로 만들고, 표준 문서를 아래 형식으로 옮기면 됩니다.

```markdown
## ID 규칙 제목
- 적용: controller, service      (controller, service, repository, mapper-xml, dto, config, component, test, java, all)
- 출처: 우리팀 개발표준 v2.1 3.2절
- 단서: (선택) 위반이면 그 줄에 꼭 보이는 코드 정규식. 예: (?i)select\s+\*

설명, 좋은 예 / 나쁜 예
```

`단서`가 있는 규칙은 LLM 이 지적한 줄(앞뒤 한 줄 포함)에 단서가 보여야 인정합니다.
`단서`가 없는 규칙(계층 책임처럼 의미를 봐야 하는 규칙)은 LLM 에 그 지적 하나만 따로 한 번 더 확인합니다.
