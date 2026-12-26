CREATE TABLE users (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    name VARCHAR(255) NOT NULL,
    role VARCHAR(16) NOT NULL DEFAULT 'FAN' CHECK (role IN ('FAN', 'ADMIN')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE matches (
    id VARCHAR(64) PRIMARY KEY,
    title VARCHAR(255) NOT NULL,
    team_a VARCHAR(128) NOT NULL,
    team_b VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'LIVE',
    current_innings INT NOT NULL DEFAULT 1,
    current_over VARCHAR(16) NOT NULL DEFAULT '0.0',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE balls (
    id BIGSERIAL PRIMARY KEY,
    match_id VARCHAR(64) NOT NULL REFERENCES matches(id) ON DELETE CASCADE,
    seq INT NOT NULL,
    innings INT NOT NULL,
    over_number INT NOT NULL,
    ball_in_over INT NOT NULL,
    batter VARCHAR(255) NOT NULL,
    bowler VARCHAR(255) NOT NULL,
    runs_batter INT NOT NULL DEFAULT 0,
    extras INT NOT NULL DEFAULT 0,
    extra_type VARCHAR(32),
    is_legal BOOLEAN NOT NULL DEFAULT TRUE,
    is_wicket BOOLEAN NOT NULL DEFAULT FALSE,
    wicket_type VARCHAR(64),
    commentary TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_balls_match_seq UNIQUE (match_id, seq)
);

CREATE INDEX idx_balls_match_innings_over
    ON balls (match_id, innings, over_number);

CREATE TABLE predictions (
    id BIGSERIAL PRIMARY KEY,
    match_id VARCHAR(64) NOT NULL REFERENCES matches(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    innings INT NOT NULL,
    over_number INT NOT NULL,
    bucket VARCHAR(16) NOT NULL CHECK (bucket IN ('0-5', '6-10', '11+')),
    points_awarded INT,
    scored BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_predictions_user_over UNIQUE (match_id, user_id, innings, over_number)
);

CREATE INDEX idx_predictions_scoring
    ON predictions (match_id, innings, over_number, scored);

CREATE INDEX idx_predictions_match_user
    ON predictions (match_id, user_id);

CREATE TABLE chat_messages (
    id BIGSERIAL PRIMARY KEY,
    match_id VARCHAR(64) NOT NULL REFERENCES matches(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user_name VARCHAR(255) NOT NULL,
    text TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_chat_messages_match_created
    ON chat_messages (match_id, created_at);
