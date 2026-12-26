-- Phase 4: Prediction cycle scoping, audit metadata, and integrity constraints.
-- Note: V1__init.sql already defines the predictions table,
-- uq_predictions_user_over UNIQUE (match_id, user_id, innings, over_number),
-- CHECK (bucket IN ('0-5', '6-10', '11+')), idx_predictions_scoring, and idx_predictions_match_user.

ALTER TABLE predictions
    ADD COLUMN cycle_number INT NOT NULL DEFAULT 1;

ALTER TABLE predictions
    ADD COLUMN actual_runs INT;

ALTER TABLE predictions
    ADD COLUMN actual_bucket VARCHAR(16);

ALTER TABLE predictions
    ADD COLUMN scored_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE predictions
    ADD CONSTRAINT chk_predictions_innings CHECK (innings IN (1, 2));

ALTER TABLE predictions
    ADD CONSTRAINT chk_predictions_over_non_negative CHECK (over_number >= 0);

ALTER TABLE predictions
    ADD CONSTRAINT chk_predictions_points CHECK (points_awarded IS NULL OR points_awarded IN (0, 3, 10));

ALTER TABLE predictions
    ADD CONSTRAINT chk_predictions_actual_bucket CHECK (actual_bucket IS NULL OR actual_bucket IN ('0-5', '6-10', '11+'));

CREATE INDEX idx_predictions_cycle_scoring
    ON predictions (match_id, cycle_number, innings, over_number, scored);
