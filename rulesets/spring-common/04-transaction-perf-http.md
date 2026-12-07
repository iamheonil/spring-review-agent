# 트랜잭션 · 성능 · HTTP (Spring Boot 3~4)

## TX-001 조회만 하는 서비스 메서드는 읽기 전용 트랜잭션을 쓴다
- 적용: service
- 출처: spring-common 샘플 / 트랜잭션
- 단서: @Transactional

데이터를 바꾸지 않고 조회만 하는 메서드에 `@Transactional` 을 붙일 때는 `@Transactional(readOnly = true)` 로 쓴다.
읽기 전용이면 JPA 는 변경 감지(스냅샷)를 건너뛰고, 읽기 전용 복제 DB 로 보내는 라우팅도 이 표시를 기준으로 한다.

나쁜 예: `findById`, `count`, `average` 처럼 조회만 하는 메서드에 그냥 `@Transactional`.
좋은 예: 클래스에 `@Transactional(readOnly = true)`, 쓰는 메서드에만 `@Transactional`.

## TX-002 같은 클래스 안에서 트랜잭션 메서드를 직접 부르지 않는다
- 적용: service, component
- 출처: spring-common 샘플 / 트랜잭션

`@Transactional` 은 스프링이 만든 프록시를 거칠 때만 동작한다. 같은 클래스 안에서 `this.create(...)` 나 `create(...)` 로 부르면
프록시를 거치지 않아 그 메서드에 붙인 트랜잭션 설정(`REQUIRES_NEW`, `readOnly`, `rollbackFor` 등)이 무시된다.

나쁜 예: 트랜잭션이 없는 메서드에서 같은 클래스의 `@Transactional` 메서드를 두 번 불러 "둘 다 성공하거나 둘 다 취소"를 기대한다.
나쁜 예: 같은 클래스의 `@Transactional(propagation = REQUIRES_NEW)` 메서드를 불러 따로 커밋되길 기대한다.
좋은 예: 바깥 메서드에 트랜잭션을 걸거나, 따로 돌아야 하는 부분은 다른 빈으로 나눈다.

## PERF-001 반복문 안에서 한 건씩 조회 쿼리를 부르지 않는다 (N+1)
- 적용: service, component, controller
- 출처: spring-common 샘플 / 성능

목록을 돌면서 항목마다 Mapper·리포지토리 조회를 부르면 목록 크기만큼 쿼리가 나간다(N+1).
`for` 문뿐 아니라 `stream().map(mapper::findById)` 도 같다. 한 번에 받는 쿼리(`WHERE id IN (...)`, 조인, JPA `fetch join`·`@EntityGraph`)로 바꾼다.

나쁜 예: `for (Long id : ids) { result.add(cartItemMapper.findById(id)); }`
좋은 예: `cartItemMapper.findByIds(ids)` 로 한 번에 받은 뒤 메모리에서 묶는다.

## HTTP-001 새 코드의 HTTP 호출은 RestTemplate 대신 RestClient 를 쓴다
- 적용: java
- 출처: spring-common 샘플 / HTTP 클라이언트 (Spring Framework 7.1 에서 RestTemplate deprecated)
- 단서: RestTemplate

Spring Framework 7.1 부터 `RestTemplate` 은 deprecated 이고 다음 메이저에서 빠질 예정이다.
새로 만드는 외부 API 호출은 `RestClient`(동기) 나 HTTP 인터페이스(`@HttpExchange`) 로 만든다. 이미 있는 코드는 그대로 둬도 된다.

나쁜 예: `new RestTemplate()`, `@Bean RestTemplate restTemplate()`
좋은 예: `RestClient.builder().baseUrl(...).build()`

## ERR-003 API 에러 응답은 ProblemDetail 형식으로 돌려준다
- 적용: controller, component
- 출처: spring-common 샘플 / 에러 응답 (RFC 9457)

`@ExceptionHandler` 에서 `Map` 이나 직접 만든 에러 클래스를 돌려주지 않는다. 화면·클라이언트가 같은 모양으로 읽을 수 있게
Spring 의 `ProblemDetail`(`type`, `title`, `status`, `detail`) 이나 `ErrorResponse` 를 돌려준다.

나쁜 예: `return ResponseEntity.status(404).body(Map.of("error", "NOT_FOUND", "message", e.getMessage()));`
좋은 예: `ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage()); return pd;`
