CREATE TABLE channel_reminder_disables (
    channel_id INTEGER PRIMARY KEY REFERENCES channels ON DELETE CASCADE
);

ALTER TABLE channel_reminders ADD COLUMN personal INTEGER NOT NULL DEFAULT 0 CHECK(personal IN (0,1));
CREATE INDEX channel_personal_reminders ON channel_reminders(created_by,due) WHERE personal=1;

ALTER TABLE channels ADD COLUMN reminder_owner INTEGER REFERENCES users ON DELETE CASCADE
    CHECK(reminder_owner IS NULL OR kind='dm');
CREATE UNIQUE INDEX personal_reminder_inbox ON channels(workspace_id,reminder_owner) WHERE reminder_owner IS NOT NULL;

CREATE TRIGGER personal_reminder_membership BEFORE INSERT ON channel_members
WHEN EXISTS (SELECT 1 FROM channels WHERE id=new.channel_id AND reminder_owner<>new.user_id) BEGIN
    SELECT RAISE(ABORT,'Personal reminder inboxes have one member');
END;

CREATE TRIGGER channel_reminders_disabled AFTER INSERT ON channel_reminder_disables BEGIN
    DELETE FROM channel_reminders WHERE channel_id=new.channel_id AND personal=0;
END;

-- Remove obsolete app metadata while keeping messages and reactions from existing polls.
DROP TRIGGER official_reminder_revocation;
DELETE FROM official_app_requests WHERE app_key IN ('polls','reminders');
DELETE FROM official_app_installations WHERE app_key IN ('polls','reminders');
