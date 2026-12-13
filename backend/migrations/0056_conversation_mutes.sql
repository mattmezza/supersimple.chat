CREATE TABLE conversation_mutes(
    channel_id INTEGER NOT NULL REFERENCES channels ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users ON DELETE CASCADE,
    PRIMARY KEY(channel_id,user_id)
);
