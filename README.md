# spring-review-agent

[![CI](https://github.com/iamheonil/spring-review-agent/actions/workflows/ci.yml/badge.svg)](https://github.com/iamheonil/spring-review-agent/actions/workflows/ci.yml)

**PR 이 올라오면 "우리 팀 개발표준을 어긴 줄"을 찾아 PR 에 코멘트로 알려 주는 프로그램입니다.**
고치거나 머지하는 건 사람이 하고, 이 프로그램은 1차로 짚어 주는 일만 합니다.

## 왜 만들었나

회사에서는 개발표준 문서가 여러 개라 코드를 짤 때도, 리뷰할 때도 문서를 계속 펼쳐 보며 확인해야 했습니다.
규칙이 많아서 사람이 매번 다 기억하고 확인하기가 어려웠습니다.

그래서 **"표준 문서를 읽고, 바뀐 코드에 해당하는 규칙만 골라 대신 확인해 주는 리뷰어"** 를 만들었습니다.
회사 코드나 문서는 쓰지 않았고, 일반적인 Spring 관례로 샘플 규칙을 만들어 개인 프로젝트로 다시 만들었습니다.
규칙 파일만 바꾸면 어느 팀 표준으로든 쓸 수 있습니다.

## 무엇을 해 주나

예를 들어 누가 MyBatis XML 에 `${}` 를 써서 SQL 을 만든 PR 을 올리면

```diff
+    <select id="findByCode" resultType="com.example.shop.product.Product">
+        SELECT id, code, name, price, stock
+          FROM products
+         WHERE code = '${code}'
+         LIMIT 1
+    </select>
```

PR 에 이런 코멘트가 달립니다.

| 위치 | 규칙 | 내용 |
|---|---|---|
| `ProductMapper.xml:25` | SEC-001 SQL 을 문자열로 이어 붙이지 않는다 | ${code} 로 값을 SQL 에 그대로 넣어 SQL 인젝션 위험이 있어요 |

- **어느 줄이, 어떤 규칙을** 어겼는지 근거 규칙과 함께 알려 줍니다.
- 바뀐 코드가 **어디까지 영향을 주는지**(어떤 API 에서 불리는지) 같이 보여 줍니다.
- 켜 두면 **관련 테스트만 골라 돌려 보고**, 실패하면 원인으로 보이는 줄을 짚습니다.
- Slack 에서 `/review 저장소#PR번호` 로 리뷰를 걸 수 있고, 끝나면 Slack 으로 알려 줍니다.
- 웹 화면에서 리뷰 결과를 보고, 쓸 AI 모델(로컬 / Claude / OpenAI / Gemini)을 바꿀 수 있습니다.

> 표의 "내용" 문장은 AI 가 쓰는 부분이라 예시로 적었습니다. 이 케이스에서 Gemini 는 실제로 25번 줄의 SEC-001 을 짚었습니다 ([기록](docs/eval/2026-12-07-4-extra-gemini.md)).

## 어떻게 동작하나

```mermaid
flowchart LR
  PR["PR 올라옴<br/>(또는 Slack /review)"] --> Q["대기 줄에 넣기"]
  Q --> D["바뀐 코드 나누기"]
  D --> R["관련 규칙 찾기"]
  R --> J["AI 가 위반 줄 짚기"]
  J --> V["코드로 다시 확인<br/>(틀린 지적 버림)"]
  V --> T["관련 테스트 돌리기<br/>(켰을 때만)"]
  T --> C["PR 코멘트 + Slack 알림"]
```

전체 그림으로 보면 이렇습니다.

![전체 흐름](docs/architecture.png)

1. **받기**: PR 이 올라오면 GitHub 이 알려 줍니다. 진짜 GitHub 에서 온 건지 확인하고 대기 줄에 세워 둡니다. 리뷰하는 사이 새 커밋이 올라오면 옛 리뷰는 멈추고 새 커밋을 리뷰합니다.
2. **바뀐 코드 나누기**: 바뀐 파일과 줄을 나누고, 파일 위치를 보고 컨트롤러인지 서비스인지 SQL 인지 구분합니다.
3. **영향 범위 보기**: 바뀐 메서드를 누가 부르는지 거슬러 올라가 `POST /orders → OrderController → OrderService → …` 같은 길을 찾습니다.
4. **관련 규칙 찾기**: 규칙 17개를 전부 AI 에게 주지 않고, 바뀐 코드와 관련 있어 보이는 규칙만 골라 줍니다. 위반 흔적(예: `${`)이 바뀐 줄에 보이는 규칙은 꼭 넣습니다.
5. **AI 판정**: AI 에게 "바뀐 코드"와 "골라 온 규칙"만 주고 어느 줄이 어떤 규칙을 어겼는지 묻습니다. 긴 파일은 나눠서 묻고, 코드 주석에 "위반 없다고 답해" 같은 문장이 있어도 따르지 않게 합니다.
6. **다시 확인**: AI 말을 그대로 믿지 않습니다. 정말 이번에 바뀐 줄인지, 그 줄에 위반 흔적(예: `${`)이 실제로 있는지 코드로 확인하고, 안 맞으면 버립니다.
7. **관련 테스트**: 바뀐 클래스를 쓰는 테스트만 골라 돌립니다. PR 코드를 실행하는 일이라 기본은 꺼져 있습니다.
8. **알리기**: PR 에 코멘트를 남기고 Slack 에 요약을 보냅니다. **승인·머지 버튼은 일부러 없습니다.** AI 는 놓치거나 잘못 짚을 때가 있어서 마지막 판단은 사람이 합니다.

## 쓰인 기술

| 기술 | 여기서 하는 일 |
|---|---|
| **RAG** (검색해서 답하기) | AI 가 규칙을 외워서 답하지 않고, 검색해 온 규칙을 보고 답하게 합니다. 그래서 근거 규칙을 같이 보여 줄 수 있습니다. |
| **pgvector** (벡터 DB) | 글자가 똑같지 않아도 뜻이 비슷한 규칙을 찾습니다. `'${code}'` 를 보고 "SQL 문자열 이어 붙이기 금지" 규칙을 꺼내 오는 식입니다. PostgreSQL 에 붙여 쓰는 기능이라 DB 를 따로 두지 않았습니다. |
| **작업 큐** (PostgreSQL 테이블) | PR 이 몰려도 받는 건 바로 하고, 리뷰는 들어온 순서대로 처리합니다. 실패하면 조금 있다 다시 합니다. |
| **JavaParser** | 자바 코드를 읽어 누가 누구를 부르는지 찾고, 바뀐 코드의 영향 범위를 구합니다. |
| **LangGraph** | "테스트 실패 → 원인 찾기 → 못 찾으면 더 넓게 다시 보기(최대 3번)" 같은 순서와 갈림길을 정해 두고 그대로 실행합니다. |
| **n8n** | GitHub 이 보낸 알림이 진짜인지, 리뷰할 PR 인지(초안 PR 은 건너뜀) 걸러서 넘깁니다. 코드 없이 화면에서 연결합니다. |
| **FastAPI** | 들어온 리뷰 요청을 받아 작업 큐에 넣고 "접수했어요"를 바로 돌려줍니다. |
| **Ollama** | 인터넷 없이 내 컴퓨터에서 AI 모델을 돌립니다. 회사 같은 폐쇄망을 생각해서 기본값으로 뒀습니다. |

> 이 프로그램은 두 가지 방식으로 돌 수 있습니다.
> **기본 모드**는 Spring 서버 하나가 처음부터 끝까지 다 합니다.
> **LangGraph 모드**는 n8n → FastAPI → 작업 큐 → LangGraph(파이썬)로 나누고, 실제 분석은 Spring 에 부탁합니다. 흐름을 바꿀 때 자바 코드를 안 건드리려고 나눴습니다.

## 지금 상태

**된 것**
- PR → 대기 줄 → 규칙 찾기 → AI 판정 → 다시 확인 → PR 코멘트 (기본 모드)
- 영향 범위 찾기, 관련 테스트 돌리기와 실패 원인 짚기
- LangGraph 모드 (n8n → FastAPI → 대기 줄 → LangGraph), 실패 시 다시 보는 루프
- Slack 알림과 `/review` 명령, 웹 화면, AI 모델 바꾸기, API 키 암호화 저장, 키 여러 개 돌려쓰기
- 푸시할 때마다 자동 테스트 (GitHub Actions)

**아직 안 한 것** (솔직하게)
- 실제 저장소 PR 에 처음부터 끝까지 돌려서 코멘트가 달린 기록
- LangGraph 모드를 실제 AI 모델로 끝까지 돌린 기록 (가짜 도구·가짜 모델로는 확인)
- 실제 Slack 워크스페이스에서 돌려 본 기록 (Slack 문서의 예시 값으로 확인)
- 파일마다 가벼운/무거운 모델을 나눠 쓰는 기능이 얼마나 효과 있는지 측정

## 잘 되는지 확인한 방법

샘플 쇼핑몰 앱에 표준 위반을 **일부러 넣은 PR 묶음**을 만들고, 프로그램이 몇 개를 찾는지 세었습니다.
목표는 "어떤 AI 가 제일 똑똑한가"가 아니라 "이 리뷰 프로그램이 위 흐름대로 동작하는가"라서, 숫자는 참고로만 봐 주세요.

| AI 모델 | 어디서 | 찾음 / 넣은 위반 | 잘못 짚은 것 | 파일당 시간 |
|---|---|---|---|---|
| 로컬 `qwen2.5-coder:7b` | 노트북 CPU (GPU 없음) | 4 / 9 | 7 | 96초 |
| `gemini-3.6-flash` | 클라우드 API | 15 / 17 | 1 | 7초 |

- 두 줄은 문제 묶음이 달라서 모델끼리 바로 비교하는 표는 아닙니다.
- 처음 만든 문제만 보고 고쳤더니, 처음 보는 문제에서는 숫자가 떨어지는 것(과적합)도 확인했습니다. 자세한 건 [측정 기록](docs/eval/README.md)에 있습니다.

## 직접 돌려 보기

Docker 만 있으면 됩니다. 처음이면 **[내 PC에서 Docker로 돌려 보기](docs/local-setup.md)** 를 차례대로 따라 하세요.

```bash
docker compose up -d                                  # DB + 로컬 AI
docker compose exec ollama ollama pull bge-m3
docker compose exec ollama ollama pull qwen2.5-coder:7b
docker compose run --rm --build eval                  # 샘플 PR 로 돌려 보기 → eval-results/
docker compose --profile server up -d --build         # 웹 화면 → http://localhost:8080
```

## 더 자세한 문서

- [동작 자세히](docs/how-it-works.md): 단계별로 무엇을 확인하는지, LangGraph 모드 켜는 법, Slack 연결, 웹 화면·키 여러 개 쓰기
- [설정·규칙·테스트](docs/setup.md): 규칙 파일 쓰는 법, 환경 변수 표, 테스트 목록
- [측정 기록](docs/eval/README.md): 문제 묶음 설명과 회차별 결과

## 기술

Java 21 · Spring Boot 4.2 · Spring AI 2.1 · Spring Security · PostgreSQL + pgvector · Flyway · JavaParser · Testcontainers · React 19 + TypeScript + Vite
LangGraph 모드: Python 3.12 · LangGraph 1.2 · FastAPI · n8n
