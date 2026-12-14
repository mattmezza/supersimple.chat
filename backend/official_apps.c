#include "chat.h"
#include "contracts.gen.h"

#include <stdio.h>
#include <string.h>

typedef struct {
    const char *key, *name, *description, *icon;
} OfficialApp;

static const OfficialApp catalog[] = {
    {"rss", "RSS Feeds", "Follow feeds and post new articles in a channel.", "rss"},
    {"reminders", "Reminders", "Schedule a private reminder or a recurring message in a channel.", "clock"},
    {"gifs", "GIFs", "Find and share GIFs from Klipy.", "image"},
    {"webhooks", "Incoming Webhooks", "Let an external service post messages to a channel.", "webhook"},
};

static const OfficialApp *find_app(const char *key)
{
    for (size_t i = 0; i < sizeof(catalog) / sizeof(*catalog); i++)
        if (!strcmp(catalog[i].key, key)) return &catalog[i];
    return NULL;
}

bool official_app_exists(const char *key)
{
    return find_app(key) != NULL;
}

static bool available(const Context *c, const OfficialApp *app)
{
    return strcmp(app->key, "gifs") || klipy_available(c->db, c->workspace);
}

bool official_app_installed(sqlite3 *db, Id workspace, const char *app_key)
{
    if (!strcmp(app_key, "reminders")) return workspace > 0;
    return number(db, "SELECT 1 FROM official_app_installations WHERE workspace_id=? AND app_key=?",
                  "is", workspace, app_key) > 0;
}

bool official_app_enabled(sqlite3 *db, Id workspace, Id channel, const char *app_key)
{
    if (!strcmp(app_key, "reminders"))
        return channel && number(db, "SELECT 1 FROM channels c WHERE c.id=? AND c.workspace_id=? AND c.archived IS NULL "
                      "AND NOT EXISTS(SELECT 1 FROM channel_reminder_disables d WHERE d.channel_id=c.id)",
                      "ii", channel, workspace) > 0;
    return channel && number(db,
        "SELECT 1 FROM official_app_installations i JOIN channels c ON c.workspace_id=i.workspace_id "
        "WHERE i.workspace_id=? AND i.app_key=? AND c.id=? AND c.archived IS NULL AND (i.workspace_enabled=1 OR "
        "(c.kind<>'dm' AND EXISTS(SELECT 1 FROM official_app_channels g WHERE g.workspace_id=i.workspace_id "
        "AND g.app_key=i.app_key AND g.channel_id=c.id)))", "isi", workspace, app_key, channel) > 0;
}

static bool member_installs(const Context *c)
{
    return number(c->db, "SELECT 1 FROM workspaces WHERE id=? AND app_install_policy='members'",
                  "i", c->workspace) > 0;
}

static bool can_manage(const Context *c)
{
    return strcmp(c->role, "guest") && channel_manage(c);
}

static bool can_enable(const Context *c, bool unrestricted)
{
    return c->channel && (can_manage(c) || (unrestricted && strcmp(c->role, "guest") &&
        channel_joined(c->db, c->channel, c->actor->id) && channel_post_allowed(c->db, c->channel, c->actor->id)));
}

static bool can_request(const Context *c)
{
    return strcmp(c->role, "guest") && (!c->channel || can_manage(c) || channel_joined(c->db, c->channel, c->actor->id));
}

static bool app_channel(sqlite3 *db, Id workspace, Id channel)
{
    return number(db, "SELECT 1 FROM channels WHERE id=? AND workspace_id=? AND kind<>'dm' AND archived IS NULL",
                  "ii", channel, workspace) > 0;
}

static bool channel_grant(const Context *c, const char *key)
{
    return c->channel && number(c->db,
        "SELECT 1 FROM official_app_channels WHERE workspace_id=? AND app_key=? AND channel_id=?",
        "isi", c->workspace, key, c->channel) > 0;
}

static void add_bool(Json *out, const char *key, bool value)
{
    add(out, key, json_object_new_boolean(value));
}

static Json *app_row(const Context *c, const OfficialApp *app)
{
    const Id ws = c->workspace;
    Json *row = json_object_new_object();
    add_text(row, "key", app->key);
    add_text(row, "name", app->name);
    add_text(row, "description", app->description);
    add_text(row, "icon", app->icon);
    bool configured = available(c, app);
    add_bool(row, "available", configured);

    sqlite3_stmt *s = sql(c->db, "SELECT workspace_enabled FROM official_app_installations WHERE workspace_id=? AND app_key=?",
                         "is", ws, app->key);
    bool installed = s && sqlite3_step(s) == SQLITE_ROW;
    bool workspace_enabled = installed && sqlite3_column_int(s, 0);
    sqlite3_finalize(s);
    bool reminders = !strcmp(app->key, "reminders");
    installed = installed || reminders;
    bool granted = reminders ? official_app_enabled(c->db, ws, c->channel, app->key)
                             : installed && channel_grant(c, app->key);
    add_bool(row, "installed", installed);
    add_bool(row, "workspace_enabled", workspace_enabled);
    add_bool(row, "granted", granted);
    add_bool(row, "enabled", configured && (granted || workspace_enabled));

    s = sql(c->db, "SELECT status FROM official_app_requests WHERE workspace_id=? AND app_key=? AND user_id=? "
                   "AND ifnull(channel_id,0)=?", "isii", ws, app->key, c->actor->id, c->channel);
    const char *status = s && sqlite3_step(s) == SQLITE_ROW ? col(s, 0) : "";
    add_bool(row, "requested", !strcmp(status, "pending"));
    add_text(row, "request_status", status);
    sqlite3_finalize(s);
    return row;
}

static Json *app_requests(const Context *c)
{
    return rows(c->db,
        "SELECT r.id,r.app_key,c.id channel_id,c.name channel," CHAT_SCOPED_NAME("u", "p", "?3") " requester "
        "FROM official_app_requests r JOIN users u ON u.id=r.user_id "
        "LEFT JOIN workspace_profiles p ON p.workspace_id=r.workspace_id AND p.user_id=u.id "
        "LEFT JOIN channels c ON c.id=r.channel_id LEFT JOIN channel_members cm ON cm.channel_id=c.id AND cm.user_id=?2 "
        "WHERE r.workspace_id=?1 AND r.status='pending' AND (r.channel_id IS NULL OR "
        "(c.kind<>'dm' AND c.archived IS NULL AND " CHAT_CHANNEL_READER("c", "cm", "'admin'") ")) "
        "ORDER BY r.requested_at,r.id LIMIT 200", "iii", c->workspace, c->actor->id, (Id)prefers_display_names(c));
}

static Json *app_catalog(const Context *c)
{
    Json *out = json_object_new_object(), *apps = json_object_new_array();
    const bool unrestricted = member_installs(c), is_admin = admin(c);
    add_text(out, "policy", unrestricted ? "members" : "approval");
    add_bool(out, "admin", is_admin);
    add_bool(out, "can_manage", can_manage(c));
    add_bool(out, "can_enable", can_enable(c, unrestricted));
    add_bool(out, "can_request", can_request(c));
    add_bool(out, "can_install", is_admin || (unrestricted && strcmp(c->role, "guest")));
    if (c->channel) {
        add_bool(out, "can_configure", can_manage(c) || channel_joined(c->db, c->channel, c->actor->id));
        sqlite3_stmt *s = sql(c->db, "SELECT name FROM channels WHERE id=?", "i", c->channel);
        if (s && sqlite3_step(s) == SQLITE_ROW) add_text(out, "channel_name", col(s, 0));
        sqlite3_finalize(s);
        if (is_admin) add(out, "webhooks", rows(c->db,
            "SELECT id,name,enabled FROM integrations WHERE workspace_id=? AND channel_id=? AND catalog_managed=1 "
            "ORDER BY name,id", "ii", c->workspace, c->channel));
    } else if (is_admin) {
        add(out, "requests", app_requests(c));
    }
    for (size_t i = 0; i < sizeof(catalog) / sizeof(*catalog); i++)
        json_object_array_add(apps, app_row(c, &catalog[i]));
    add(out, "apps", apps);
    return out;
}

static bool install_app(const Context *c, const OfficialApp *app)
{
    return run_sql(c->db,
        "INSERT INTO official_app_installations(workspace_id,app_key,installed_by) VALUES(?,?,?) ON CONFLICT DO NOTHING",
        "isi", c->workspace, app->key, c->actor->id);
}

static bool grant_app(const Context *c, const OfficialApp *app, Id channel)
{
    return run_sql(c->db,
        "INSERT INTO official_app_channels(workspace_id,app_key,channel_id,granted_by) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
        "isii", c->workspace, app->key, channel, c->actor->id);
}

static bool resolve_app_requests(const Context *c, const OfficialApp *app, Id channel, const char *decision)
{
    return run_sql(c->db, "UPDATE official_app_requests SET status=?,decided_at=unixepoch(),decided_by=? "
        "WHERE workspace_id=? AND app_key=? AND status='pending' AND ifnull(channel_id,0)=?",
        "siisi", decision, c->actor->id, c->workspace, app->key, channel);
}

static bool request_app(const Context *c, const OfficialApp *app)
{
    return run_sql(c->db, "INSERT INTO official_app_requests(workspace_id,app_key,channel_id,user_id) VALUES(?,?,nullif(?,0),?) "
        "ON CONFLICT(workspace_id,app_key,user_id,ifnull(channel_id,0)) DO UPDATE SET "
        "status='pending',requested_at=unixepoch(),decided_at=NULL,decided_by=NULL WHERE status<>'pending'",
        "isii", c->workspace, app->key, c->channel, c->actor->id);
}

enum AppResult { APP_SAVED, APP_DENIED, APP_INVALID, APP_MISSING, APP_INACTIVE, APP_UNAVAILABLE, APP_ERROR };

static enum AppResult saved(bool success)
{
    return success ? APP_SAVED : APP_ERROR;
}

static enum AppResult decide_request(const Context *c, Id id, bool approve, const OfficialApp **app)
{
    if (c->channel || !admin(c)) return APP_DENIED;
    if (!id) return APP_INVALID;
    sqlite3_stmt *s = sql(c->db,
        "SELECT r.app_key,r.channel_id,r.user_id,m.role FROM official_app_requests r "
        "JOIN members m ON m.workspace_id=r.workspace_id AND m.user_id=r.user_id "
        "WHERE r.id=? AND r.workspace_id=? AND r.status='pending'", "ii", id, c->workspace);
    bool found = s && sqlite3_step(s) == SQLITE_ROW;
    *app = found ? find_app(col(s, 0)) : NULL;
    Id channel = found ? sqlite3_column_int64(s, 1) : 0;
    Id requester = found ? sqlite3_column_int64(s, 2) : 0;
    bool eligible = found && strcmp(col(s, 3), "guest");
    sqlite3_finalize(s);
    if (!*app) return APP_MISSING;

    Id scope = 0;
    if (channel && (!channel_access(c->db, channel, c->actor->id, &scope, NULL) || scope != c->workspace ||
                    !app_channel(c->db, c->workspace, channel))) return APP_MISSING;
    if (approve) {
        if (!available(c, *app)) return APP_UNAVAILABLE;
        if (!eligible || (channel && (!channel_access(c->db, channel, requester, NULL, NULL) ||
                                      !channel_joined(c->db, channel, requester)))) return APP_INACTIVE;
        return saved(install_app(c, *app) && (!channel || grant_app(c, *app, channel)) &&
                     resolve_app_requests(c, *app, 0, "approved") &&
                     (!channel || resolve_app_requests(c, *app, channel, "approved")));
    }
    return saved(run_sql(c->db, "UPDATE official_app_requests SET status='denied',decided_at=unixepoch(),decided_by=? "
                         "WHERE id=? AND workspace_id=?", "iii", c->actor->id, id, c->workspace));
}

static enum AppResult webhook_action(const Context *c, const official_app_action_input *p, bool create, char token[65])
{
    if (!c->channel || !admin(c)) return APP_DENIED;
    if (!channel_grant(c, "webhooks")) return APP_INACTIVE;
    if (create) {
        const char *name = request_string(c->req, p->name);
        char digest[65];
        if (!name_ok(name, 80)) return APP_INVALID;
        if (!random_hex(token, 32)) return APP_ERROR;
        sha(token, digest);
        return saved(run_sql(c->db,
            "INSERT INTO integrations(workspace_id,channel_id,created_by,name,kind,token,catalog_managed) "
            "VALUES(?,?,?,?,'inbound',?,1)", "iiiss", c->workspace, c->channel, c->actor->id, name, digest));
    }
    if (!p->id) return APP_INVALID;
    if (!run_sql(c->db, "DELETE FROM integrations WHERE id=? AND workspace_id=? AND channel_id=? AND catalog_managed=1",
                 "iii", (Id)p->id, c->workspace, c->channel)) return APP_ERROR;
    return sqlite3_changes(c->db) ? APP_SAVED : APP_MISSING;
}

static enum AppResult change_app(const Context *c, const official_app_action_input *p, const char *action,
                                 const OfficialApp **app, char token[65])
{
    if (!strcmp(action, "policy")) {
        if (c->channel || !admin(c)) return APP_DENIED;
        if (!p->has_policy) return APP_INVALID;
        return saved(run_sql(c->db, "UPDATE workspaces SET app_install_policy=? WHERE id=?", "si",
                             request_string(c->req, p->policy), c->workspace));
    }
    if (!strcmp(action, "approve") || !strcmp(action, "deny"))
        return decide_request(c, p->id, !strcmp(action, "approve"), app);
    *app = find_app(request_string(c->req, p->app));
    if (!*app) return APP_INVALID;
    const char *key = (*app)->key;
    const bool is_admin = admin(c);
    const bool gifs = !strcmp(key, "gifs");

    if (!strcmp(key, "reminders")) {
        if (!c->channel || !can_manage(c)) return APP_DENIED;
        if (!strcmp(action, "disable"))
            return saved(run_sql(c->db, "INSERT OR IGNORE INTO channel_reminder_disables VALUES(?)", "i", c->channel));
        if (!strcmp(action, "enable"))
            return saved(run_sql(c->db, "DELETE FROM channel_reminder_disables WHERE channel_id=?", "i", c->channel));
        return APP_INVALID;
    }
    if (!strcmp(action, "request")) {
        if (!can_request(c)) return APP_DENIED;
        if (!available(c, *app)) return APP_UNAVAILABLE;
        if (c->channel ? official_app_enabled(c->db, c->workspace, c->channel, key) :
                         official_app_installed(c->db, c->workspace, key)) return APP_INACTIVE;
        return saved(request_app(c, *app));
    }
    if (!strcmp(action, "install")) {
        bool unrestricted = !gifs && member_installs(c);
        if (!(is_admin || (unrestricted && strcmp(c->role, "guest"))) ||
            (c->channel && !can_enable(c, unrestricted))) return APP_DENIED;
        if (!available(c, *app)) return APP_UNAVAILABLE;
        return saved(install_app(c, *app) && (!c->channel || grant_app(c, *app, c->channel)) &&
                     resolve_app_requests(c, *app, 0, "approved") &&
                     (!c->channel || resolve_app_requests(c, *app, c->channel, "approved")));
    }
    if (!strcmp(action, "enable") || !strcmp(action, "disable")) {
        if (!strcmp(action, "disable")) {
            if (!c->channel || !can_manage(c)) return APP_DENIED;
            return saved(run_sql(c->db, "DELETE FROM official_app_channels WHERE workspace_id=? AND app_key=? AND channel_id=?",
                                 "isi", c->workspace, key, c->channel));
        }
        if ((gifs && !is_admin) || !can_enable(c, member_installs(c))) return APP_DENIED;
        if (!available(c, *app)) return APP_UNAVAILABLE;
        if (!official_app_installed(c->db, c->workspace, key)) return APP_INACTIVE;
        return saved(grant_app(c, *app, c->channel) && resolve_app_requests(c, *app, c->channel, "approved"));
    }
    if (!strcmp(key, "webhooks") && (!strcmp(action, "webhook-create") || !strcmp(action, "webhook-delete")))
        return webhook_action(c, p, !strcmp(action, "webhook-create"), token);
    if (c->channel || !is_admin) return APP_DENIED;
    if (!strcmp(action, "uninstall")) {
        return saved(run_sql(c->db, "DELETE FROM official_app_installations WHERE workspace_id=? AND app_key=?",
                   "is", c->workspace, key) && run_sql(c->db, "UPDATE official_app_requests SET status='denied',"
                   "decided_at=unixepoch(),decided_by=? WHERE workspace_id=? AND app_key=? AND status='pending'",
                   "iis", c->actor->id, c->workspace, key) &&
                   (!gifs || run_sql(c->db, "DELETE FROM official_gif_config WHERE workspace_id=?", "i", c->workspace)));
    }
    if (gifs && (!strcmp(action, "workspace-enable") || !strcmp(action, "workspace-disable"))) {
        bool enable = !strcmp(action, "workspace-enable");
        if (enable) {
            if (!available(c, *app)) return APP_UNAVAILABLE;
            if (!install_app(c, *app) || !resolve_app_requests(c, *app, 0, "approved")) return APP_ERROR;
        } else if (!official_app_installed(c->db, c->workspace, key)) return APP_INACTIVE;
        return saved(run_sql(c->db, "UPDATE official_app_installations SET workspace_enabled=? "
                             "WHERE workspace_id=? AND app_key=?", "iis", (Id)enable, c->workspace, key));
    }
    return APP_INVALID;
}

bare_response *official_apps(bare_request *r)
{
    Context c;
    bool write = bare_request_method(r) == BARE_POST;
    if (!context_open(&c, r, write) || (c.channel && !app_channel(c.db, c.workspace, c.channel))) {
        context_close(&c);
        return problem(r, 404, "Apps are unavailable in this workspace or channel.");
    }
    if (!write) {
        Json *out = app_catalog(&c);
        context_close(&c);
        return reply(r, out, 200);
    }

    official_app_action_input input;
    if (official_app_action_input_bind(r, &input) != BARE_OK) {
        context_close(&c);
        return problem(r, 422, "Check the app settings.");
    }
    const char *action = request_string(r, input.action);
    const OfficialApp *app = NULL;
    char token[65] = "";
    enum AppResult result = change_app(&c, &input, action, &app, token);
    if (result == APP_SAVED) {
        const char *detail = app ? app->name : request_string(r, input.policy);
        char event[32], scope[120];
        snprintf(event, sizeof(event), "app.%s", action);
        if (c.channel) {
            snprintf(scope, sizeof(scope), "%s (channel %lld)", detail, c.channel);
            detail = scope;
        }
        audit(c.db, c.workspace, c.actor->id, event, detail);
        if (!context_commit(&c)) result = APP_ERROR;
    }
    context_close(&c);
    switch (result) {
        case APP_DENIED: return problem(r, 403, "You do not have permission to change these app settings.");
        case APP_INVALID: return problem(r, 422, "Check the app settings.");
        case APP_MISSING: return problem(r, 404, "This app request or webhook is no longer available.");
        case APP_INACTIVE: return problem(r, 409, "The app or request has changed. Refresh and try again.");
        case APP_UNAVAILABLE: return problem(r, 503, "This app is currently unavailable.");
        case APP_ERROR: return problem(r, 500, "The app settings could not be saved.");
        case APP_SAVED: break;
    }
    Json *out = json_object_new_object();
    add_bool(out, "ok", true);
    if (*token) add_text(out, "token", token);
    return reply(r, out, 200);
}
