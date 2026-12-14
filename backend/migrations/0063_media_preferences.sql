ALTER TABLE user_preferences ADD COLUMN gif_autoplay INTEGER NOT NULL DEFAULT 1 CHECK(gif_autoplay IN (0,1));
ALTER TABLE user_preferences ADD COLUMN mirror_local_video INTEGER NOT NULL DEFAULT 1 CHECK(mirror_local_video IN (0,1));
