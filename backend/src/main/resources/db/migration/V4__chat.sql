-- Phase 5: Deterministic descending index for fetching latest chat messages per match.
-- Note: V1__init.sql already defines chat_messages (id, match_id, user_id, user_name, text, created_at)
-- and idx_chat_messages_match_created (match_id, created_at).
-- Per AGENTS.md, flagged messages (HTTP 422) are neither persisted nor broadcast, so no flagged column is added.

CREATE INDEX idx_chat_messages_match_created_desc
    ON chat_messages (match_id, created_at DESC, id DESC);
