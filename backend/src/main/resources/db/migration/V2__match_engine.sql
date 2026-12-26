-- Phase 2: Match engine cycle tracking and atomic sequence generation.
-- Note: V1__init.sql already defines uq_balls_match_seq UNIQUE (match_id, seq)
-- and intentionally has no unique constraint on (match_id, innings, over_number, ball_in_over)
-- so extras and subsequent demo match cycles never collide.

ALTER TABLE matches
    ADD COLUMN current_cycle INT NOT NULL DEFAULT 1;

ALTER TABLE matches
    ADD COLUMN overs_per_innings INT NOT NULL DEFAULT 5;

ALTER TABLE matches
    ADD COLUMN next_seq INT NOT NULL DEFAULT 1;

ALTER TABLE balls
    ADD COLUMN cycle_number INT NOT NULL DEFAULT 1;

CREATE INDEX idx_balls_match_cycle_seq
    ON balls (match_id, cycle_number, seq);

CREATE INDEX idx_balls_match_cycle_innings_seq
    ON balls (match_id, cycle_number, innings, seq);
