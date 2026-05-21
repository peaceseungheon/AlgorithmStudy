-- AlgoStudy V1: initial schema (all 10 tables per data model)
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- ============================================================
-- users
-- ============================================================
CREATE TABLE users (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  email VARCHAR(254) NOT NULL UNIQUE,
  password_hash VARCHAR(72) NOT NULL CHECK (char_length(password_hash) >= 60),
  display_name VARCHAR(80) NOT NULL,
  llm_daily_budget_cents INT NOT NULL DEFAULT 500 CHECK (llm_daily_budget_cents >= 0),
  timezone VARCHAR(40) NOT NULL DEFAULT 'Asia/Seoul',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ============================================================
-- refresh_token
-- ============================================================
CREATE TABLE refresh_token (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash CHAR(64) NOT NULL UNIQUE,
  issued_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at TIMESTAMPTZ NOT NULL,
  revoked_at TIMESTAMPTZ,
  replaced_by_token_id UUID REFERENCES refresh_token(id) ON DELETE SET NULL,
  client_ip INET,
  user_agent VARCHAR(255),
  CHECK (expires_at > issued_at)
);
CREATE INDEX idx_refresh_token_user_active ON refresh_token(user_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_refresh_token_expires    ON refresh_token(expires_at) WHERE revoked_at IS NULL;

-- ============================================================
-- problem
-- ============================================================
CREATE TABLE problem (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  title VARCHAR(200) NOT NULL CHECK (char_length(title) >= 1),
  description_md TEXT NOT NULL,
  difficulty VARCHAR(10) NOT NULL CHECK (difficulty IN ('EASY','MEDIUM','HARD')),
  source VARCHAR(20) NOT NULL CHECK (source IN ('MANUAL','AI_GENERATED','IMPORTED')),
  language_hints JSONB NOT NULL DEFAULT '[]',
  test_cases JSONB NOT NULL
    CHECK (jsonb_typeof(test_cases) = 'array' AND jsonb_array_length(test_cases) >= 1),
  time_limit_ms INT NOT NULL DEFAULT 5000 CHECK (time_limit_ms BETWEEN 100 AND 60000),
  memory_limit_kb INT NOT NULL DEFAULT 262144 CHECK (memory_limit_kb BETWEEN 16384 AND 1048576),
  constraints_md TEXT,
  expected_complexity VARCHAR(60),
  created_by_user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  ai_generation_id UUID,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_problem_difficulty  ON problem(difficulty);
CREATE INDEX idx_problem_source      ON problem(source);
CREATE INDEX idx_problem_created_at  ON problem(created_at DESC);

-- ============================================================
-- tag
-- ============================================================
CREATE TABLE tag (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  name VARCHAR(60) NOT NULL UNIQUE,
  slug VARCHAR(40) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9_-]+$'),
  description VARCHAR(200),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ============================================================
-- problem_tag (M:N)
-- ============================================================
CREATE TABLE problem_tag (
  problem_id UUID NOT NULL REFERENCES problem(id) ON DELETE CASCADE,
  tag_id     UUID NOT NULL REFERENCES tag(id)     ON DELETE CASCADE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (problem_id, tag_id)
);
CREATE INDEX idx_problem_tag_tag_problem ON problem_tag(tag_id, problem_id);

-- ============================================================
-- attempt
-- ============================================================
CREATE TABLE attempt (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  problem_id UUID NOT NULL REFERENCES problem(id) ON DELETE RESTRICT,
  review_card_id UUID,
  language VARCHAR(20) NOT NULL CHECK (language IN ('python','java','javascript')),
  code TEXT NOT NULL CHECK (char_length(code) <= 100000),
  code_hash CHAR(64) NOT NULL,
  status VARCHAR(20) NOT NULL DEFAULT 'SUBMITTED'
    CHECK (status IN ('SUBMITTED','JUDGING','ACCEPTED','WRONG_ANSWER',
                      'TIME_LIMIT','MEMORY_LIMIT','RUNTIME_ERROR',
                      'COMPILE_ERROR','SYSTEM_ERROR')),
  verdict_summary VARCHAR(80),
  passed_cases SMALLINT CHECK (passed_cases IS NULL OR passed_cases >= 0),
  total_cases  SMALLINT CHECK (total_cases  IS NULL OR total_cases  >= 0),
  runtime_ms_max INT,
  memory_kb_max INT,
  judge_result JSONB,
  used_hint_levels SMALLINT NOT NULL DEFAULT 0 CHECK (used_hint_levels BETWEEN 0 AND 3),
  submitted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  judged_at TIMESTAMPTZ,
  CHECK (passed_cases IS NULL OR total_cases IS NULL OR passed_cases <= total_cases)
);
CREATE INDEX idx_attempt_user_submitted   ON attempt(user_id, submitted_at DESC);
CREATE INDEX idx_attempt_problem_status   ON attempt(problem_id, status);
CREATE INDEX idx_attempt_user_problem     ON attempt(user_id, problem_id, submitted_at DESC);
CREATE INDEX idx_attempt_status_judged    ON attempt(status, judged_at)
  WHERE status IN ('SUBMITTED','JUDGING');

-- ============================================================
-- review_card (FSRS)
-- ============================================================
CREATE TABLE review_card (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  problem_id UUID NOT NULL REFERENCES problem(id) ON DELETE CASCADE,
  state VARCHAR(15) NOT NULL DEFAULT 'NEW'
    CHECK (state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
  stability DOUBLE PRECISION NOT NULL DEFAULT 0 CHECK (stability >= 0),
  difficulty DOUBLE PRECISION NOT NULL DEFAULT 5.0
    CHECK (difficulty BETWEEN 1.0 AND 10.0),
  lapses SMALLINT NOT NULL DEFAULT 0 CHECK (lapses >= 0),
  reps   SMALLINT NOT NULL DEFAULT 0 CHECK (reps   >= 0),
  due_date TIMESTAMPTZ NOT NULL,
  last_review TIMESTAMPTZ,
  first_acceptance_attempt_id UUID REFERENCES attempt(id) ON DELETE SET NULL,
  last_correct_code TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT uq_review_card_user_problem UNIQUE (user_id, problem_id)
);
CREATE INDEX idx_review_card_user_due     ON review_card(user_id, due_date);
CREATE INDEX idx_review_card_user_state   ON review_card(user_id, state);
CREATE INDEX idx_review_card_due_overdue  ON review_card(user_id, due_date)
  WHERE state IN ('LEARNING','REVIEW','RELEARNING');

-- forward FK
ALTER TABLE attempt
  ADD CONSTRAINT fk_attempt_review_card
  FOREIGN KEY (review_card_id) REFERENCES review_card(id) ON DELETE SET NULL;

-- ============================================================
-- review_log
-- ============================================================
CREATE TABLE review_log (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  review_card_id UUID NOT NULL REFERENCES review_card(id) ON DELETE CASCADE,
  rating VARCHAR(10) NOT NULL CHECK (rating IN ('AGAIN','HARD','GOOD','EASY')),
  reviewed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  elapsed_days DOUBLE PRECISION NOT NULL CHECK (elapsed_days >= 0),
  scheduled_days DOUBLE PRECISION NOT NULL CHECK (scheduled_days >= 0),
  prev_state VARCHAR(15) NOT NULL CHECK (prev_state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
  prev_stability  DOUBLE PRECISION NOT NULL,
  prev_difficulty DOUBLE PRECISION NOT NULL,
  new_state VARCHAR(15) NOT NULL CHECK (new_state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
  new_stability  DOUBLE PRECISION NOT NULL,
  new_difficulty DOUBLE PRECISION NOT NULL,
  attempt_id UUID REFERENCES attempt(id) ON DELETE SET NULL,
  fsrs_param_version VARCHAR(20) NOT NULL DEFAULT 'v4-default'
);
CREATE INDEX idx_review_log_card_reviewed ON review_log(review_card_id, reviewed_at DESC);
CREATE INDEX idx_review_log_reviewed      ON review_log(reviewed_at DESC);

-- ============================================================
-- ai_interaction
-- ============================================================
CREATE TABLE ai_interaction (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  type VARCHAR(15) NOT NULL CHECK (type IN ('REVIEW','HINT','GENERATE')),
  problem_id UUID REFERENCES problem(id) ON DELETE SET NULL,
  attempt_id UUID REFERENCES attempt(id) ON DELETE SET NULL,
  cache_key CHAR(64) NOT NULL,
  cache_hit BOOLEAN NOT NULL DEFAULT false,
  model VARCHAR(60) NOT NULL,
  prompt_version VARCHAR(20) NOT NULL,
  input_tokens INT NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
  output_tokens INT NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
  cost_cents INT NOT NULL DEFAULT 0 CHECK (cost_cents >= 0),
  request_payload JSONB NOT NULL,
  response_payload JSONB,
  parsed_result JSONB,
  status VARCHAR(15) NOT NULL DEFAULT 'SUCCEEDED'
    CHECK (status IN ('SUCCEEDED','FAILED','REJECTED_BUDGET')),
  error_code VARCHAR(40),
  error_message TEXT,
  latency_ms INT,
  cached_until TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT chk_ai_attempt_required
    CHECK ((type IN ('REVIEW','HINT')) = (attempt_id IS NOT NULL))
);
CREATE INDEX idx_ai_user_created    ON ai_interaction(user_id, created_at);
CREATE INDEX idx_ai_cache_key_btree ON ai_interaction(cache_key);
CREATE INDEX idx_ai_type_created    ON ai_interaction(type, created_at DESC);

ALTER TABLE problem
  ADD CONSTRAINT fk_problem_ai_generation
  FOREIGN KEY (ai_generation_id) REFERENCES ai_interaction(id) ON DELETE SET NULL;

-- ============================================================
-- job
-- ============================================================
CREATE TABLE job (
  id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  seq BIGSERIAL NOT NULL UNIQUE,
  type VARCHAR(40) NOT NULL
    CHECK (type IN ('GRADE_ATTEMPT','AI_REVIEW','AI_HINT','AI_GENERATE_PROBLEM')),
  status VARCHAR(15) NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED')),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
  payload JSONB NOT NULL,
  result JSONB,
  error_code VARCHAR(40),
  error_message TEXT,
  attempt_count SMALLINT NOT NULL DEFAULT 0 CHECK (attempt_count BETWEEN 0 AND 10),
  lease_until TIMESTAMPTZ,
  worker_id VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  started_at TIMESTAMPTZ,
  completed_at TIMESTAMPTZ
);
CREATE INDEX idx_job_pending_seq    ON job(seq) WHERE status='PENDING';
CREATE INDEX idx_job_type_pending   ON job(type, seq) WHERE status='PENDING';
CREATE INDEX idx_job_running_lease  ON job(lease_until) WHERE status='RUNNING';
CREATE INDEX idx_job_user_created   ON job(user_id, created_at DESC);
