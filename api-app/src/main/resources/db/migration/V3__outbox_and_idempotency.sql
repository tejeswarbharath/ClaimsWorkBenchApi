CREATE TABLE transactional_outbox (
    id UUID PRIMARY KEY,
    aggregate_type VARCHAR(60) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_id UUID NOT NULL UNIQUE,
    event_type VARCHAR(80) NOT NULL,
    topic VARCHAR(150) NOT NULL,
    message_key VARCHAR(150) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(30) NOT NULL CHECK (
        status IN ('PENDING', 'IN_PROGRESS', 'SENT', 'DEAD_LETTER')
    ),
    attempt_count INT NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    max_attempts INT NOT NULL DEFAULT 5 CHECK (max_attempts >= 1),
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL,
    sent_at TIMESTAMPTZ
);

CREATE INDEX idx_outbox_pending_schedule
    ON transactional_outbox (status, next_attempt_at ASC)
    WHERE status IN ('PENDING', 'IN_PROGRESS');

CREATE INDEX idx_outbox_aggregate
    ON transactional_outbox (aggregate_id, created_at DESC);

CREATE TABLE processed_events (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    claim_id UUID,
    consumer_group VARCHAR(150) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_processed_events_claim
    ON processed_events (claim_id, processed_at DESC);
