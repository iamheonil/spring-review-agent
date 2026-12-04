-- 화면에서 바꾸는 설정. API 키 같은 비밀값은 암호화(AES-GCM)해서 넣는다 (secret = true).
CREATE TABLE app_setting (
    key          VARCHAR(100) PRIMARY KEY,
    value        TEXT         NOT NULL,
    secret       BOOLEAN      NOT NULL DEFAULT FALSE,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 어떤 AI 로 리뷰했는지, 언제 시작·끝났는지 (대시보드용)
ALTER TABLE review_job ADD COLUMN ai_provider VARCHAR(20);
ALTER TABLE review_job ADD COLUMN ai_model    VARCHAR(100);
ALTER TABLE review_job ADD COLUMN started_at  TIMESTAMPTZ;
ALTER TABLE review_job ADD COLUMN finished_at TIMESTAMPTZ;

-- 측정 실행 기록. 화면에서 측정을 돌리고 결과를 비교한다.
CREATE TABLE eval_run (
    id            BIGSERIAL PRIMARY KEY,
    status        VARCHAR(20)  NOT NULL DEFAULT 'RUNNING',  -- RUNNING, DONE, FAILED
    ai_provider   VARCHAR(20),
    ai_model      VARCHAR(200),
    total_cases   INT          NOT NULL DEFAULT 0,
    done_cases    INT          NOT NULL DEFAULT 0,
    tp            INT,
    fn            INT,
    fp            INT,
    duration_ms   BIGINT,
    report_md     TEXT,
    cases         JSONB,
    error         TEXT,
    started_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ
);
