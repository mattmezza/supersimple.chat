ALTER TABLE workspaces ADD COLUMN app_install_policy TEXT NOT NULL DEFAULT 'approval'
    CHECK(app_install_policy IN ('approval','members'));

CREATE UNIQUE INDEX channel_workspace_identity ON channels(workspace_id,id);

CREATE TABLE official_app_installations (
    workspace_id INTEGER NOT NULL REFERENCES workspaces ON DELETE CASCADE,
    app_key TEXT NOT NULL CHECK(app_key IN ('rss','reminders','polls','gifs','webhooks')),
    installed_by INTEGER REFERENCES users ON DELETE SET NULL,
    installed_at INTEGER NOT NULL DEFAULT (unixepoch()),
    workspace_enabled INTEGER NOT NULL DEFAULT 0 CHECK(workspace_enabled IN (0,1)),
    CHECK(workspace_enabled=0 OR app_key='gifs'),
    PRIMARY KEY(workspace_id,app_key)
);

CREATE TABLE official_app_channels (
    workspace_id INTEGER NOT NULL,
    app_key TEXT NOT NULL,
    channel_id INTEGER NOT NULL,
    granted_by INTEGER REFERENCES users ON DELETE SET NULL,
    granted_at INTEGER NOT NULL DEFAULT (unixepoch()),
    PRIMARY KEY(workspace_id,app_key,channel_id),
    FOREIGN KEY(workspace_id,app_key) REFERENCES official_app_installations ON DELETE CASCADE,
    FOREIGN KEY(workspace_id,channel_id) REFERENCES channels(workspace_id,id) ON DELETE CASCADE
);
CREATE INDEX official_app_channels_scope ON official_app_channels(workspace_id,channel_id);

CREATE TABLE official_app_requests (
    id INTEGER PRIMARY KEY,
    workspace_id INTEGER NOT NULL,
    app_key TEXT NOT NULL CHECK(app_key IN ('rss','reminders','polls','gifs','webhooks')),
    channel_id INTEGER,
    user_id INTEGER NOT NULL,
    status TEXT NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','approved','denied')),
    requested_at INTEGER NOT NULL DEFAULT (unixepoch()),
    decided_at INTEGER,
    decided_by INTEGER REFERENCES users ON DELETE SET NULL,
    FOREIGN KEY(workspace_id,user_id) REFERENCES members ON DELETE CASCADE,
    FOREIGN KEY(workspace_id,channel_id) REFERENCES channels(workspace_id,id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX official_app_request_scope ON official_app_requests(workspace_id,app_key,user_id,ifnull(channel_id,0));
CREATE INDEX official_app_requests_channel ON official_app_requests(workspace_id,channel_id);
CREATE INDEX official_app_requests_member ON official_app_requests(workspace_id,user_id);

ALTER TABLE integrations ADD COLUMN catalog_managed INTEGER NOT NULL DEFAULT 0
    CHECK(catalog_managed IN (0,1) AND (catalog_managed=0 OR kind='inbound'));

CREATE TRIGGER official_webhook_revocation AFTER DELETE ON official_app_channels
WHEN old.app_key='webhooks' BEGIN
    DELETE FROM integrations WHERE workspace_id=old.workspace_id AND channel_id=old.channel_id AND catalog_managed=1;
END;

CREATE TRIGGER official_app_channel_enabled AFTER INSERT ON official_app_channels BEGIN
    UPDATE channels SET revision=revision+1 WHERE workspace_id=new.workspace_id AND id=new.channel_id;
END;
CREATE TRIGGER official_app_channel_disabled AFTER DELETE ON official_app_channels BEGIN
    UPDATE channels SET revision=revision+1 WHERE workspace_id=old.workspace_id AND id=old.channel_id;
END;
CREATE TRIGGER official_app_workspace_scope_changed AFTER UPDATE OF workspace_enabled ON official_app_installations
WHEN old.workspace_enabled<>new.workspace_enabled BEGIN
    UPDATE channels SET revision=revision+1 WHERE workspace_id=new.workspace_id AND archived IS NULL;
END;
CREATE TRIGGER official_app_workspace_scope_removed AFTER DELETE ON official_app_installations
WHEN old.workspace_enabled=1 BEGIN
    UPDATE channels SET revision=revision+1 WHERE workspace_id=old.workspace_id AND archived IS NULL;
END;
