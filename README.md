# spring-review-agent

Spring Boot / Spring Framework 프로젝트의 PR을 **팀 개발표준 문서 기준으로 자동 점검**하는 리뷰 에이전트입니다.
PR이 올라오면 바뀐 코드와 관련된 표준 규칙을 RAG로 찾아 위반을 짚고, 근거 문서 위치와 함께 PR 코멘트로 남깁니다.
머지 판단은 사람이 합니다.

- **규칙 세트 교체**: 표준 문서를 Markdown 규칙 세트로 넣으면 프로젝트마다 다른 표준으로 점검합니다.
- **로컬 모델만으로 동작**: 기본 설정은 Ollama(채팅·임베딩)라 외부 API 없이 돌아갑니다. 외부 API를 쓸 수 없는 환경을 염두에 두고 설계했습니다.
- **근거 없는 지적은 버림**: LLM이 낸 지적은 코드로 다시 확인해서, 검색된 규칙이 아니거나 이번 PR에서 바뀐 줄이 아니면 뺍니다.

![흐름도](docs/architecture.png)

## 진행 상황

| 단계 | 내용 | 상태 |
|---|---|---|
| 1 | 웹훅 → 작업 큐 → Diff 분석 + 표준 RAG → 근거 검증 → PR 코멘트 | 완료 |
| 2 | 영향도 분석(JavaParser 호출 관계), 관련 테스트 실행, 실패 시 Diff 분석으로 되돌아가는 루프, Gitea 연동 | 예정 |
| 3 | 변경 난이도별 모델 라우팅, Slack 알림, 정확도·처리 시간 측정표 | 예정 |

## 동작 방식 (1단계)

1. **웹훅 수신** `POST /webhooks/github`
   `X-Hub-Signature-256` HMAC 서명을 검증하고, `pull_request` 의 opened / synchronize / reopened 만 받습니다.
   작업을 큐에 넣고 바로 `202` 를 돌려줍니다. 같은 커밋은 한 번만 등록됩니다.
2. **작업 큐** PostgreSQL 테이블 `review_job`
   워커는 `FOR UPDATE SKIP LOCKED` 로 작업을 꺼내므로 여러 대를 띄워도 같은 작업을 두 번 처리하지 않습니다.
   실패하면 30초부터 두 배씩 늘려 다시 시도하고, 횟수를 다 쓰면 `FAILED` 로 남깁니다.
   10분 넘게 `RUNNING` 인 작업은 워커가 죽은 것으로 보고 다시 꺼냅니다.
   Kafka나 Redis 없이 DB 하나로 해결해서 설치할 것을 줄였습니다.
3. **단계별 상태 저장** `review_step`
   `FETCH_DIFF → RETRIEVE_RULES → JUDGE → VERIFY → PUBLISH` 각 단계 결과를 JSON으로 저장합니다.
   예를 들어 코멘트 등록에서 실패하면 다시 돌 때 LLM 판정은 하지 않고 저장된 결과를 씁니다.
4. **Diff 분석** unified diff를 파일별로 나누고 새 파일 기준 줄 번호를 붙입니다. 경로로 계층(controller, service, repository, mapper-xml 등)을 추정합니다.
5. **표준 검색 (RAG)** 바뀐 코드로 pgvector에서 비슷한 규칙을 찾고, 그 계층에 적용되지 않는 규칙은 뺍니다.
6. **판정** LLM에 바뀐 코드와 검색된 규칙만 주고 JSON으로 지적을 받습니다. 파일 하나가 실패해도 나머지는 계속합니다.
7. **근거 검증** 규칙 ID가 검색 결과에 있는지, 줄 번호가 실제로 바뀐 줄인지 코드로 확인합니다. 뺀 지적 수는 리포트에 표시합니다.
8. **PR 코멘트** 같은 PR에 다시 푸시하면 새 코멘트를 달지 않고 기존 코멘트를 고칩니다.

## 규칙 세트

`rulesets/<이름>/` 폴더 하나가 규칙 세트 하나입니다. `rulesets/spring-common` 은 일반적인 Spring 관례를 정리한 **샘플**입니다.

```markdown
## SEC-001 SQL 을 문자열로 이어 붙이지 않는다
- 적용: repository, service, mapper-xml
- 출처: 우리팀 개발표준 v2.1 4.1절

사용자 입력을 SQL 문자열에 + 로 붙이면 SQL 인젝션이 생긴다. MyBatis 에서는 #{} 를 쓴다.
```

- `적용`: `controller`, `service`, `repository`, `mapper-xml`, `dto`, `config`, `test`, `java`(Java 파일 전체), `all`
- `출처`: 리포트에 근거로 표시됩니다. 없으면 파일 이름을 씁니다.
- 시작할 때 규칙을 임베딩하는데, 내용이 바뀐 규칙만 다시 임베딩하고 지워진 규칙은 뺍니다.

저장소마다 다른 규칙 세트를 쓰려면:

```yaml
review:
  default-ruleset: spring-common
  repositories:
    my-org/billing-api: billing-standard
```

## 실행

```bash
export WEBHOOK_SECRET=아무-비밀값
export GITHUB_TOKEN=ghp_...        # PR 조회·코멘트 권한
docker compose up -d
docker compose exec ollama ollama pull qwen2.5-coder:7b
docker compose exec ollama ollama pull bge-m3
```

GitHub 저장소 Settings → Webhooks 에 `http://<서버>:8080/webhooks/github`, Content type `application/json`,
Secret 은 `WEBHOOK_SECRET` 과 같은 값, 이벤트는 Pull requests 로 등록합니다.

| 설정 | 기본값 | 설명 |
|---|---|---|
| `CHAT_MODEL` | `qwen2.5-coder:7b` | 판정 모델 |
| `EMBEDDING_MODEL` / `EMBEDDING_DIMENSIONS` | `bge-m3` / `1024` | 임베딩 모델과 차원 (모델을 바꾸면 차원도 맞춰야 함) |
| `GITHUB_API_URL` | `https://api.github.com` | GitHub Enterprise 면 `https://<호스트>/api/v3` |
| `SPRING_PROFILES_ACTIVE=cloud` | | 판정만 Claude API 로 (임베딩은 로컬 유지), `ANTHROPIC_API_KEY` 필요 |

## 테스트

```bash
./gradlew test
```

- 단위 테스트: diff 파싱, 웹훅 서명(GitHub 문서 예시 값), 규칙 파싱, 근거 검증, 리포트
- 통합 테스트(Testcontainers, `pgvector/pgvector:pg17`): 웹훅 → 큐 → 파이프라인 → 코멘트,
  실패 후 끝난 단계 건너뛰기, 재시도 소진 시 `FAILED`, 워커 4개가 작업 40개를 동시에 꺼낼 때 중복 없음.
  LLM 과 GitHub 만 대역으로 바꾸고 DB 와 벡터 검색은 실제로 돕니다. Docker 가 필요합니다.

## 기술

Java 21 · Spring Boot 4.2 · Spring AI 2.1 · PostgreSQL + pgvector · Flyway · Ollama · Testcontainers
