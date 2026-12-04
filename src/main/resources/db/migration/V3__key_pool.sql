-- 예비 API 키. 기본 설정(설정 화면 위쪽 카드)의 키가 한도에 걸리면 우선순위 순서로 넘어간다.
-- 본인이 가진 키(개인 키, 회사 키, 다른 회사 AI 키)를 묶어 쓰는 용도. 키 원문은 암호화해서 넣는다.
CREATE TABLE ai_key (
    id          BIGSERIAL PRIMARY KEY,
    label       VARCHAR(100) NOT NULL,
    provider    VARCHAR(20)  NOT NULL,             -- OLLAMA, ANTHROPIC, OPENAI, GEMINI
    api_key     TEXT         NOT NULL DEFAULT '',  -- SecretCipher 로 암호화 (Ollama 는 빈 값)
    base_url    VARCHAR(300) NOT NULL DEFAULT '',
    model       VARCHAR(100) NOT NULL DEFAULT '',  -- 비우면 위쪽 카드의 그 회사 모델
    priority    INT          NOT NULL DEFAULT 100, -- 작을수록 먼저
    enabled     BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 키별 하루 사용량. ref 는 'primary:ANTHROPIC' (기본 설정) 또는 'key:12' (예비 키).
CREATE TABLE ai_key_usage (
    ref            VARCHAR(40) NOT NULL,
    day            DATE        NOT NULL,
    calls          BIGINT      NOT NULL DEFAULT 0,
    failures       BIGINT      NOT NULL DEFAULT 0,
    rate_limited   BIGINT      NOT NULL DEFAULT 0,
    input_tokens   BIGINT      NOT NULL DEFAULT 0,
    output_tokens  BIGINT      NOT NULL DEFAULT 0,
    last_used_at   TIMESTAMPTZ,
    PRIMARY KEY (ref, day)
);
