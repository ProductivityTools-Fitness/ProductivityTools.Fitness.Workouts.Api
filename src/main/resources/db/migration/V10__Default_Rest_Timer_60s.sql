-- Default rest between sets is now one minute instead of 1:30.
ALTER TABLE fitness_user ALTER COLUMN default_rest_timer_seconds SET DEFAULT 60;

-- Users still on the old default pick up the new one; custom values are left alone.
UPDATE fitness_user
SET default_rest_timer_seconds = 60
WHERE default_rest_timer_seconds IS NULL OR default_rest_timer_seconds = 90;
