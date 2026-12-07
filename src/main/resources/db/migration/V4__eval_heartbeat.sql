-- 측정이 살아 있는지. 돌고 있는 측정은 30초마다 고친다.
-- 명령줄 측정을 Ctrl+C 로 끊거나 컨테이너가 죽으면 RUNNING 으로 남아 화면의 "측정 시작"을 막았다 (2026-12-07)
ALTER TABLE eval_run ADD COLUMN heartbeat_at TIMESTAMPTZ NOT NULL DEFAULT now();
