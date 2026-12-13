CREATE TABLE poll_options (
    message_id INTEGER NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    position INTEGER NOT NULL CHECK(position BETWEEN 1 AND 8),
    emoji TEXT NOT NULL,
    PRIMARY KEY(message_id,position),
    UNIQUE(message_id,emoji)
);
