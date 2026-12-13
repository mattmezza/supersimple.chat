ALTER TABLE push_subscriptions ADD COLUMN native_instance TEXT NOT NULL DEFAULT '';
CREATE UNIQUE INDEX push_native_instance
ON push_subscriptions(user_id,native_instance) WHERE native_instance<>'';
