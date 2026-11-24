ALTER TABLE fitness_user ADD COLUMN is_admin BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE fitness_user
SET is_admin = TRUE
WHERE LOWER(email) IN ('pwujczyk@gmail.com', 'pwujczyk@google.com');
