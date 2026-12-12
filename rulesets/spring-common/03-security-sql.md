# 보안과 SQL

## SEC-001 SQL 을 문자열로 이어 붙이지 않는다
- 적용: repository, service, mapper-xml
- 출처: spring-common 샘플 / 보안과 SQL
- 단서: \$\{|(?i)"[^"]*\b(select|insert|update|delete|where|order by)\b[^"]*"\s*\+

사용자 입력을 SQL 문자열에 `+` 로 붙이면 SQL 인젝션이 생긴다. 바인딩 변수를 쓴다.
MyBatis 에서는 `#{}` 를 쓰고 `${}` 는 쓰지 않는다. 정렬 컬럼처럼 꼭 필요하면 허용 목록으로 검사한 값만 넣는다.

## SEC-002 비밀번호·키를 코드에 적지 않는다
- 적용: all
- 출처: spring-common 샘플 / 보안과 SQL
- 단서: (?i)(password|passwd|pwd|secret|api_?key|token)\w*\s*=\s*"

DB 비밀번호, API 키, 암호화 키를 소스나 설정 파일에 그대로 쓰지 않는다. 환경 변수나 비밀 저장소에서 읽는다.

## SQL-001 SELECT * 를 쓰지 않는다
- 적용: mapper-xml, repository
- 출처: spring-common 샘플 / 보안과 SQL
- 단서: (?i)select\s+\*

필요한 컬럼만 적는다. 컬럼이 늘면 불필요한 데이터를 읽고, 결과 매핑이 조용히 바뀐다.

## SQL-002 목록 조회에는 건수 제한을 둔다
- 적용: mapper-xml, repository
- 출처: spring-common 샘플 / 보안과 SQL
- 단서: (?i)<select\b|\bselect\b|\bfrom\b|\bwhere\b|order\s+by

화면이나 API 로 나가는 목록 조회는 페이징(`LIMIT/OFFSET`, `ROWNUM`, `Pageable`)이나 최대 건수를 둔다.
조건 없이 전체를 읽는 쿼리는 데이터가 늘면 장애가 된다.
지적은 SQL 이 적힌 줄(XML 의 `<select>`·`SELECT`·`FROM`, 자바 문자열 쿼리)에 한다. Mapper 인터페이스의 메서드 선언 줄은 지적하지 않는다.
`COUNT(*)` 처럼 한 건만 돌려주는 쿼리는 대상이 아니다.
