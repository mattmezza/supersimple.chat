CREATE TABLE android_signins (
    id TEXT PRIMARY KEY,
    origin TEXT NOT NULL,
    challenge TEXT NOT NULL,
    expires INTEGER NOT NULL,
    invitation TEXT NOT NULL DEFAULT '',
    signup_link TEXT NOT NULL DEFAULT '',
    verification TEXT NOT NULL DEFAULT '',
    nonce_hash TEXT NOT NULL DEFAULT '',
    identity_hash TEXT NOT NULL DEFAULT '',
    code_hash TEXT NOT NULL DEFAULT '',
    user_id INTEGER REFERENCES users(id) ON DELETE CASCADE,
    workspace_id INTEGER REFERENCES workspaces(id) ON DELETE SET NULL
) STRICT;
CREATE INDEX android_signins_expires ON android_signins(expires);
