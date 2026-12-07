# 측정 결과 2026-12-07 16:13

- 모델: gemini / gemini-3.6-flash · 예비 키로 넘어감, 실제로 답한 키: 기본 설정 8회, 개인 Gemini (gemini-3.6-flash) 11회
- 테스트 실행: off
- 규칙 세트: spring-common (색인 17건)
- 케이스 묶음: cases-modern
- 케이스 14개, 점검한 파일 27개, 총 216초 (파일당 평균 8초)

| 지표 | 값 |
|---|---|
| 맞힌 지적 (정답 10건 중) | 6 |
| 놓친 지적 | 4 |
| 잘못된 지적 | 1 |
| 재현율 (맞힘 / 정답) | 60.0% |
| 정밀도 (맞힘 / 남긴 지적) | 85.7% |
| 근거 확인·재확인에서 뺀 지적 | 0 |

| 케이스 | 파일 | 맞힘 | 놓침 | 잘못 | 근거 확인·재확인에서 뺌 | 검색된 규칙 | LLM 지적 | 판정 실패 | 테스트 감지 | 모델 | 시간 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| m01-readonly-missing-average 조회만 하는데 그냥 @Transactional (리뷰 평균 별점) | 2 | 1 | 0 | 0 | 0 | 12 | 1 | 0 | - | {DEFAULT=2} | 13.137초 |
| m02-readonly-missing-low-stock 조회만 하는데 그냥 @Transactional (재고 부족 상품) | 2 | 1 | 0 | 0 | 0 | 12 | 1 | 0 | - | {DEFAULT=2} | 9.076초 |
| m03-self-call-two-creates 트랜잭션 없는 메서드에서 같은 클래스 @Transactional 메서드 두 번 호출 (쿠폰) | 2 | 1 | 0 | 1 [TX-002@CouponServiceImpl.java:53] | 0 | 12 | 2 | 0 | - | {DEFAULT=2} | 27.116초 |
| m04-self-call-requires-new 같은 클래스의 REQUIRES_NEW 메서드 직접 호출 (주문 감사 기록) | 3 | 1 | 0 | 0 | 0 | 16 | 1 | 0 | - | {DEFAULT=3} | 21.999초 |
| m05-n-plus-one-for-loop for 문 안에서 한 건씩 조회 (장바구니) | 2 | 0 | 1 [PERF-001] | 0 | 0 | 12 | 0 | 1 | - | {DEFAULT=2} | 13.392초 |
| m06-n-plus-one-stream stream().map(mapper::findById) 로 한 건씩 조회 (주문) | 2 | 0 | 1 [PERF-001] | 0 | 0 | 12 | 0 | 1 | - | {DEFAULT=2} | 15.234초 |
| m07-new-rest-template-client 새 결제 클라이언트를 RestTemplate 으로 | 1 | 0 | 1 [HTTP-001] | 0 | 0 | 5 | 0 | 0 | - | - | 11.721초 (오류: java.lang.IllegalStateException: 모든 파일 판정 실패 (모델 연결 확인 필요)) |
| m08-rest-template-bean 설정 클래스에 RestTemplate 빈 등록 | 1 | 0 | 1 [HTTP-001] | 0 | 0 | 4 | 0 | 0 | - | - | 6.899초 (오류: java.lang.IllegalStateException: 모든 파일 판정 실패 (모델 연결 확인 필요)) |
| m09-error-map-response 공통 예외 처리에서 Map 으로 에러 응답 | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 18.166초 |
| m10-error-custom-body 컨트롤러 @ExceptionHandler 가 직접 만든 에러 클래스로 응답 (리뷰) | 1 | 1 | 0 | 0 | 0 | 6 | 1 | 0 | - | {DEFAULT=1} | 15.831초 |
| m11-clean-rest-client 정상: RestClient 결제 클라이언트 + 읽기 전용 조회 | 3 | 0 | 0 | 0 | 0 | 18 | 0 | 2 | - | {DEFAULT=3} | 15.973초 |
| m12-clean-in-query 정상: IN 쿼리로 한 번에 받고 메모리에서 묶음 | 4 | 0 | 0 | 0 | 0 | 21 | 0 | 3 | - | {DEFAULT=4} | 30.017초 |
| m13-clean-problem-detail 정상: 공통 예외 처리를 ProblemDetail 로 | 1 | 0 | 0 | 0 | 0 | 6 | 0 | 0 | - | - | 8.176초 (오류: java.lang.IllegalStateException: 모든 파일 판정 실패 (모델 연결 확인 필요)) |
| m14-clean-outer-transaction 정상: 바깥 메서드에 트랜잭션, 안에서 같은 클래스 메서드 호출 | 2 | 0 | 0 | 0 | 0 | 12 | 0 | 0 | - | - | 9.375초 (오류: java.lang.IllegalStateException: 모든 파일 판정 실패 (모델 연결 확인 필요)) |
