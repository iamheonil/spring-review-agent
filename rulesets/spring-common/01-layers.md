# 계층 구조

## CTRL-001 컨트롤러에는 비즈니스 로직을 두지 않는다
- 적용: controller
- 출처: spring-common 샘플 / 계층 구조

컨트롤러는 요청을 받아 검증하고 서비스를 호출해 결과를 돌려주는 일만 한다.
계산, 상태 변경, 여러 저장소를 엮는 처리, 리포지토리나 Mapper 직접 호출은 서비스 계층에 둔다.

나쁜 예: 컨트롤러에서 `orderMapper.insert(...)` 를 직접 부르거나 금액을 계산한다.
위반 아님: 서비스 메서드 하나를 부르고 결과를 응답 DTO 로 바꿔 돌려주기만 하는 메서드 (`return XxxResponse.from(xxxService.find(id));`).

## CTRL-002 요청 본문은 검증 애너테이션으로 검증한다
- 적용: controller
- 출처: spring-common 샘플 / 계층 구조

`@RequestBody` 로 받는 DTO 에는 `@Valid` (또는 `@Validated`) 를 붙이고, DTO 필드에 `@NotNull`, `@Size` 같은 제약을 둔다.
컨트롤러 안에서 if 문으로 하나씩 검사하지 않는다.

## CTRL-003 컨트롤러는 엔티티를 그대로 응답하지 않는다
- 적용: controller
- 출처: spring-common 샘플 / 계층 구조

JPA 엔티티나 DB 테이블과 1:1 인 객체를 그대로 반환하면 내부 필드가 노출되고 지연 로딩 문제가 생긴다.
응답 전용 DTO 로 바꿔서 반환한다.

## SVC-001 트랜잭션은 서비스 계층에서 건다
- 적용: controller, repository
- 출처: spring-common 샘플 / 계층 구조
- 단서: @Transactional

`@Transactional` 은 서비스 클래스나 서비스 메서드에 둔다. 컨트롤러나 Mapper·리포지토리에 두지 않는다.
서비스 클래스에 붙은 `@Transactional` 은 이 규칙의 위반이 아니다.

## DI-001 필드 주입 대신 생성자 주입을 쓴다
- 적용: java
- 출처: spring-common 샘플 / 계층 구조
- 단서: @Autowired

필드에 `@Autowired` 를 붙이지 않는다. `final` 필드와 생성자(또는 Lombok `@RequiredArgsConstructor`)로 주입한다.
테스트에서 대역을 넣기 쉽고, 순환 참조를 시작할 때 발견할 수 있다.
