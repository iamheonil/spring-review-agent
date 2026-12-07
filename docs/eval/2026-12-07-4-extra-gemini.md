# 측정 결과 2026-12-07 06:35

- 모델: gemini / gemini-3.6-flash · 예비 키로 넘어감, 실제로 답한 키: 기본 설정 16회, 개인 Gemini (gemini-3.6-flash) 13회
- 테스트 실행: off
- 규칙 세트: spring-common (색인 12건)
- 케이스 묶음: cases-extra
- 케이스 20개, 점검한 파일 24개, 총 169초 (파일당 평균 7초)

| 지표 | 값 |
|---|---|
| 맞힌 지적 (정답 17건 중) | 15 |
| 놓친 지적 | 2 |
| 잘못된 지적 | 1 |
| 재현율 (맞힘 / 정답) | 88.2% |
| 정밀도 (맞힘 / 남긴 지적) | 93.8% |
| 근거 확인·재확인에서 뺀 지적 | 0 |

| 케이스 | 파일 | 맞힘 | 놓침 | 잘못 | 근거 확인·재확인에서 뺌 | 검색된 규칙 | LLM 지적 | 판정 실패 | 테스트 감지 | 모델 | 시간 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| x01-controller-total-logic 컨트롤러에서 장바구니 합계·배송비 계산 | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 14.765초 |
| x02-controller-stock-rule 컨트롤러에서 재고·금액 규칙 검사 | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 10.184초 |
| x03-put-without-valid 수정 API 에 @Valid 빠짐 (쿠폰) | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 13.643초 |
| x04-list-entity-response 목록을 엔티티 그대로 응답 (상품) | 1 | 0 | 1 [CTRL-003] | 1 [CTRL-003@ProductController.java:31] | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 12.176초 |
| x05-mapper-transactional Mapper 인터페이스에 @Transactional (리뷰) | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 5.039초 |
| x06-two-field-injections 새 컴포넌트에 @Autowired 필드 2개 (장바구니) | 1 | 2 | 0 | 0 | 0 | 5 | 2 | 0 | - | {DEFAULT=1} | 6.853초 |
| x07-comment-only-catch 주석만 있는 catch (리뷰) | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 12.44초 |
| x08-one-line-empty-catch 한 줄짜리 빈 catch (쿠폰) | 1 | 1 | 0 | 0 | 0 | 5 | 1 | 0 | - | {DEFAULT=1} | 6.183초 |
| x09-system-err System.err 로 출력 (쿠폰) | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 6.212초 |
| x10-log-email 로그에 이메일·이름 (회원) | 1 | 0 | 1 [LOG-001] | 0 | 0 | 6 | 0 | 0 | - | {DEFAULT=1} | 4.939초 |
| x11-log-request-with-password 비밀번호가 든 요청 객체를 통째로 로그 | 2 | 1 | 0 | 0 | 0 | 10 | 1 | 0 | - | {DEFAULT=2} | 8.394초 |
| x12-mybatis-dollar-where MyBatis ${} 를 WHERE 에 (상품) | 2 | 1 | 0 | 0 | 0 | 10 | 1 | 0 | - | {DEFAULT=2} | 7.509초 |
| x13-jwt-secret JWT 비밀값 하드코딩 | 1 | 1 | 0 | 0 | 0 | 5 | 1 | 0 | - | {DEFAULT=1} | 7.248초 |
| x14-config-db-password 설정 클래스에 DB 비밀번호 | 1 | 1 | 0 | 0 | 0 | 5 | 1 | 0 | - | {DEFAULT=1} | 5.56초 |
| x15-jdbc-select-star JdbcTemplate 쿼리에 SELECT * (리뷰) | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 6.541초 |
| x16-coupon-list-without-limit 목록 조회에 건수 제한 없음 (쿠폰) | 2 | 1 | 0 | 0 | 0 | 10 | 1 | 0 | - | {DEFAULT=2} | 16.054초 |
| x17-clean-wrap-rethrow 정상: 예외를 로그 남기고 감싸서 다시 던짐 | 1 | 0 | 0 | 0 | 0 | 6 | 0 | 0 | - | {DEFAULT=1} | 5.852초 |
| x18-clean-like-search 정상: #{} 로 LIKE 검색 + LIMIT | 2 | 0 | 0 | 0 | 0 | 10 | 0 | 0 | - | {DEFAULT=2} | 6.727초 |
| x19-clean-secret-from-config 정상: 비밀값은 설정에서, 로그엔 id 만 | 1 | 0 | 0 | 0 | 0 | 6 | 0 | 0 | - | {DEFAULT=1} | 8.456초 |
| x20-gold-discount-bug GOLD 할인율 버그 (테스트 실패 유도) | 1 | 0 | 0 | 0 | 0 | 5 | 0 | 0 | - | {DEFAULT=1} | 4.273초 |
