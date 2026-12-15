CREATE TABLE IF NOT EXISTS pomodoro_sessions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    topic TEXT NOT NULL CHECK (length(topic) BETWEEN 1 AND 120),
    duration_minutes INTEGER NOT NULL CHECK (duration_minutes BETWEEN 1 AND 1440),
    completed_at TEXT NOT NULL,
    note TEXT NOT NULL DEFAULT '' CHECK (length(note) <= 500)
);
