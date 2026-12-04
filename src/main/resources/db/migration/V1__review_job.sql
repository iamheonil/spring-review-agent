-- PR 리뷰 작업 큐. 워커 여러 대가 FOR UPDATE SKIP LOCKED 로 겹치지 않게 꺼내 간다.
CREATE TABLE review_job (
    id           BIGSERIAL PRIMARY KEY,
    repository   VARCHAR(200) NOT NULL,
    pr_number    INT          NOT NULL,
    head_sha     VARCHAR(64)  NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'QUEUED',  -- QUEUED, RUNNING, DONE, FAILED
    attempts     INT          NOT NULL DEFAULT 0,
    next_run_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    locked_at    TIMESTAMPTZ,
    last_error   TEXT,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_review_job_commit UNIQUE (repository, pr_number, head_sha)
);

CREATE INDEX idx_review_job_claim ON review_job (status, next_run_at);

-- 단계별 결과. 작업이 중간에 실패해도 다시 돌 때 끝난 단계는 건너뛴다.
CREATE TABLE review_step (
    job_id       BIGINT       NOT NULL REFERENCES review_job (id) ON DELETE CASCADE,
    step         VARCHAR(40)  NOT NULL,
    output       JSONB        NOT NULL,
    completed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (job_id, step)
);

-- 규칙 임베딩 캐시. 내용이 바뀐 규칙만 다시 임베딩한다.
CREATE TABLE rule_index (
    ruleset      VARCHAR(100) NOT NULL,
    rule_id      VARCHAR(100) NOT NULL,
    document_id  UUID         NOT NULL,
    content_hash VARCHAR(64)  NOT NULL,
    indexed_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (ruleset, rule_id)
);
