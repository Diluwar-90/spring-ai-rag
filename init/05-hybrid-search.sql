-- GIN index for fast PostgreSQL full-text search (hybrid dense + lexical retrieval)
CREATE INDEX IF NOT EXISTS idx_vector_store_content_fts
    ON vector_store USING GIN (to_tsvector('english', content));

