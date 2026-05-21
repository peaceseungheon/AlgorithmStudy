CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX idx_problem_title_trgm ON problem USING GIN (title gin_trgm_ops);
