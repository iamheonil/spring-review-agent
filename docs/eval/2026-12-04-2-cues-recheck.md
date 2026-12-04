# 측정 결과 2026-12-04 06:00

- 모델: 기본 모델 1개
- 테스트 실행: process
- 규칙 세트: spring-common (색인 12건)
- 케이스 10개, 총 1722초

| 지표 | 값 |
|---|---|
| 맞힌 지적 (정답 8건 중) | 8 |
| 놓친 지적 | 0 |
| 잘못된 지적 | 4 |
| 재현율 (맞힘 / 정답) | 100.0% |
| 정밀도 (맞힘 / 남긴 지적) | 66.7% |
| 근거 확인·재확인에서 뺀 지적 | 6 |

| 케이스 | 맞힘 | 놓침 | 잘못 | 근거 확인·재확인에서 뺌 | 검색된 규칙 | LLM 지적 | 판정 실패 | 테스트 감지 | 모델 | 시간 |
|---|---|---|---|---|---|---|---|---|---|---|
| 01-controller-calls-mapper 컨트롤러에서 Mapper 직접 호출 | 1 | 0 | 1 [CTRL-001@OrderController.java:19] | 1 | 6 | 3 | 0 | O (NO_TESTS) | {DEFAULT=1} | 223.131초 |
| 02-system-out System.out 으로 로그 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | O (PASSED) | {DEFAULT=1} | 101.958초 |
| 03-empty-catch 예외를 잡고 아무것도 안 함 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | O (PASSED) | {DEFAULT=1} | 78.726초 |
| 04-mybatis-dollar MyBatis ${} 로 정렬 컬럼 주입 | 1 | 0 | 1 [SQL-002@OrderMapper.java:15] | 1 | 16 | 3 | 0 | O (PASSED) | {DEFAULT=3} | 248.864초 |
| 05-select-star SELECT * 추가 | 1 | 0 | 1 [SQL-002@OrderMapper.java:15] | 0 | 10 | 2 | 0 | O (PASSED) | {DEFAULT=2} | 212.792초 |
| 06-hardcoded-secret API 키 하드코딩 | 1 | 0 | 0 | 0 | 5 | 1 | 0 | O (NO_TESTS) | {DEFAULT=1} | 86.33초 |
| 07-field-injection @Autowired 필드 주입 | 1 | 0 | 0 | 0 | 5 | 1 | 0 | O (NO_TESTS) | {DEFAULT=1} | 64.062초 |
| 08-log-password 로그에 비밀번호 출력 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | O (NO_TESTS) | {DEFAULT=1} | 75.087초 |
| 09-clean-change 위반 없는 정상 변경 (4개 계층) | 0 | 0 | 1 [SQL-002@OrderMapper.xml:22] | 3 | 28 | 4 | 0 | O (PASSED) | {DEFAULT=5} | 448.221초 |
| 10-discount-bug 할인율 버그 (테스트 실패 유도) | 0 | 0 | 0 | 1 | 5 | 1 | 0 | O (FAILED), 원인 줄 O | {DEFAULT=1} | 183.023초 |
