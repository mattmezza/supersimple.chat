CREATE TABLE official_gif_config (
    workspace_id INTEGER PRIMARY KEY REFERENCES workspaces ON DELETE CASCADE,
    api_key TEXT NOT NULL CHECK(length(api_key) BETWEEN 1 AND 256),
    signing_key TEXT NOT NULL CHECK(length(signing_key)=64)
);

CREATE TRIGGER official_gif_config_added AFTER INSERT ON official_gif_config BEGIN
    UPDATE channels SET revision=revision+1
    WHERE workspace_id=new.workspace_id AND archived IS NULL AND EXISTS (
        SELECT 1 FROM official_app_installations i
        WHERE i.workspace_id=new.workspace_id AND i.app_key='gifs' AND (
            i.workspace_enabled=1 OR EXISTS (
                SELECT 1 FROM official_app_channels g
                WHERE g.workspace_id=i.workspace_id AND g.app_key='gifs' AND g.channel_id=channels.id
            )
        )
    );
END;
