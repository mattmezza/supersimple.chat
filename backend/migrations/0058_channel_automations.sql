ALTER TABLE messages ADD COLUMN official_app TEXT CHECK(official_app IN ('rss','reminders'));

CREATE TABLE channel_feeds (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    channel_id INTEGER NOT NULL REFERENCES channels ON DELETE CASCADE,
    created_by INTEGER REFERENCES users ON DELETE SET NULL,
    url TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    initialized INTEGER NOT NULL DEFAULT 0,
    failures INTEGER NOT NULL DEFAULT 0,
    due INTEGER NOT NULL DEFAULT (unixepoch()),
    job_id INTEGER,
    UNIQUE(channel_id,url)
);
CREATE INDEX channel_feeds_due ON channel_feeds(due);

CREATE TABLE channel_feed_entries (
    feed_id INTEGER NOT NULL REFERENCES channel_feeds ON DELETE CASCADE,
    digest TEXT NOT NULL,
    PRIMARY KEY(feed_id,digest)
) WITHOUT ROWID;

CREATE TABLE channel_reminders (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    channel_id INTEGER NOT NULL REFERENCES channels ON DELETE CASCADE,
    created_by INTEGER NOT NULL REFERENCES users ON DELETE CASCADE,
    body TEXT NOT NULL,
    due INTEGER NOT NULL,
    repeat TEXT NOT NULL CHECK(repeat IN ('','daily','weekdays','weekly')),
    timezone TEXT NOT NULL,
    wall_seconds INTEGER NOT NULL CHECK(wall_seconds BETWEEN 0 AND 86399),
    job_id INTEGER
);
CREATE INDEX channel_reminders_due ON channel_reminders(due);
CREATE INDEX channel_reminders_channel ON channel_reminders(channel_id);

CREATE INDEX channel_automation_job_history ON bare_jobs(available_at,id)
WHERE kind='channel_automation' AND state IN ('done','failed');

CREATE TRIGGER official_feed_revocation AFTER DELETE ON official_app_channels
WHEN old.app_key='rss' BEGIN
    DELETE FROM channel_feeds WHERE channel_id=old.channel_id;
END;

CREATE TRIGGER official_reminder_revocation AFTER DELETE ON official_app_channels
WHEN old.app_key='reminders' BEGIN
    DELETE FROM channel_reminders WHERE channel_id=old.channel_id;
END;
