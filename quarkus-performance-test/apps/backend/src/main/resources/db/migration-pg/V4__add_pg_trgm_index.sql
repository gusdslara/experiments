CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX IF NOT EXISTS idx_tasks_title_trgm ON tasks USING GIN (LOWER(title) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_tasks_desc_trgm ON tasks USING GIN (LOWER(COALESCE(description, '')) gin_trgm_ops);
