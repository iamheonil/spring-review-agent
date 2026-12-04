# 예외와 로그

## ERR-001 예외를 잡고 아무것도 하지 않으면 안 된다
- 적용: java
- 출처: spring-common 샘플 / 예외와 로그
- 단서: catch\s*\(

`catch` 블록을 비워 두거나 주석만 두지 않는다. 처리할 수 없으면 다시 던지고, 처리했다면 로그를 남긴다.
`catch (Exception e)` 로 모든 예외를 뭉뚱그려 잡지 않는다.

## ERR-002 printStackTrace 와 System.out 을 쓰지 않는다
- 적용: java
- 출처: spring-common 샘플 / 예외와 로그
- 단서: System\.(out|err)|printStackTrace

`e.printStackTrace()`, `System.out.println`, `System.err.println` 대신 SLF4J 로거를 쓴다.
예외를 로그로 남길 때는 메시지만이 아니라 예외 객체를 마지막 인자로 넘겨 스택이 남게 한다.

## LOG-001 로그에 비밀번호·토큰·개인정보를 남기지 않는다
- 적용: java
- 출처: spring-common 샘플 / 예외와 로그
- 단서: (?i)\b(log|logger)\.(trace|debug|info|warn|error)\b

비밀번호, 인증 토큰, 주민등록번호, 전화번호, 카드번호를 로그에 그대로 출력하지 않는다.
요청 객체 전체를 `toString()` 으로 찍으면 이런 값이 섞여 나가므로 필요한 필드만 남기거나 가린다.
