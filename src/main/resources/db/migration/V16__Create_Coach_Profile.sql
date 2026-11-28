CREATE TABLE coach_profile (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE REFERENCES fitness_user(id) ON DELETE CASCADE,
    goal TEXT,
    weekly_schedule TEXT,
    equipment_notes TEXT,
    injuries_notes TEXT,
    preferred_duration_minutes INTEGER DEFAULT 45,
    custom_instructions TEXT,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);
