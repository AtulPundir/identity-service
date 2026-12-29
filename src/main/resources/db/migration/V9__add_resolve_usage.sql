-- Migration V9: Add resolve_usage table
-- Per-user daily counter for POST /api/v1/users/resolve-or-create.
-- Used to rate-limit contact enumeration (identity.resolve.daily-limit, default 300/day).

CREATE TABLE resolve_usage (
    id VARCHAR(30) PRIMARY KEY,
    user_id VARCHAR(30) NOT NULL,
    usage_date DATE NOT NULL,
    count INTEGER DEFAULT 0 NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT NOW() NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT NOW() NOT NULL,
    CONSTRAINT uk_resolve_usage_user_date UNIQUE (user_id, usage_date)
);

CREATE INDEX idx_resolve_usage_user_date ON resolve_usage(user_id, usage_date);
