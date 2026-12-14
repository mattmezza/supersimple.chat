#include "chat.h"
#include "embedded.h"
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
/* ponytail: include the sources to reach their statics; app-test links without these objects. */
#include "chat.c"
#include "links.c"
#include "live.c"
#include "push.c"
#include "app_automations.c"

static double cpu_ms(void)
{
    struct timespec now;
    clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &now);
    return now.tv_sec * 1e3 + now.tv_nsec / 1e6;
}

static double render_ms(const char *text, Buffer *out)
{
    Context c = {0};
    double start = cpu_ms();
    message_markup(out, text, &c, false);
    return cpu_ms() - start;
}

static char *repeat(const char *piece, size_t total)
{
    size_t n = strlen(piece);
    char *text = malloc(total + 1);
    assert(text);
    for (size_t i = 0; i < total; i++) text[i] = piece[i % n];
    text[total] = 0;
    return text;
}

static void untrusted_text(void)
{
    /* A quoted attribute name once left the scanner on a stray '>' forever. */
    Metadata site = {0};
    metadata("<html><head><meta a\">\"><meta property=\"og:title\" content=\"Fine &amp; done\"></head>", &site);
    assert(!strcmp(site.title, "Fine & done"));

    Buffer b = {0};
    message_markup(&b, "[site](https://example.com/a) **bold** `code`", &(Context){0}, false);
    assert(b.data && strstr(b.data, "href=\"https://example.com/a\"") && strstr(b.data, "<strong>bold</strong>") &&
           strstr(b.data, "<code>code</code>"));
    clear(&b);
    /* Each pattern was quadratic: unmatched '[', a far "](" with a bad URL, unmatched marks, unclosed fences. */
    const char *const hostile[] = {"[", "[[[[](xxxxxxxxxxxxxxxxxxxxxxxxxxxxxx", "**a*", "_", "~~`", "```a\n"};
    for (size_t i = 0; i < sizeof(hostile) / sizeof(*hostile); i++) {
        char *text = repeat(hostile[i], 32000);
        double ms = render_ms(text, &b);
        if (ms > 100) fprintf(stderr, "markup pattern %zu took %.1f ms\n", i, ms);
        assert(!b.failed && ms < 100);
        clear(&b);
        free(text);
    }
}

/* Message text, link previews and names reach markup only escaped, and script URLs never become links. */
static void escaped_markup(void)
{
    Buffer b = {0};
    message_markup(&b, "<img src=x onerror=alert(1)> [x](javascript:alert(1)) `<b>`", &(Context){0}, false);
    assert(b.data && !strstr(b.data, "<img") && !strstr(b.data, "<b>") && !strstr(b.data, "href=\"javascript:") &&
           strstr(b.data, "&lt;img src=x onerror=alert(1)&gt;") && strstr(b.data, "<code>&lt;b&gt;</code>"));
    clear(&b);
    Json *cards = json_tokener_parse("[{\"url\":\"javascript:alert(1)\",\"host\":\"<h>\",\"title\":\"<t>\","
                                     "\"description\":\"\\\"><script>\"}]");
    render_link_cards(&b, cards);
    assert(b.data && strstr(b.data, "href=\"about:invalid\"") && strstr(b.data, "&lt;h&gt;") && strstr(b.data, "&lt;t&gt;") &&
           strstr(b.data, "&quot;&gt;&lt;script&gt;") && !strstr(b.data, "<script"));
    clear(&b);
    json_object_put(cards);
#ifdef APP_HTML
    Json *person = json_tokener_parse("{\"name\":\"O'Neil <b>\",\"initials\":\"<i\",\"color\":\"x\\\" onclick=\\\"\"}");
    view_avatar(&b, person, NULL);
    view_person_name(&b, person, false, false);
    assert(b.data && strstr(b.data, "title=\"O&#39;Neil &lt;b&gt;\"") && strstr(b.data, "&lt;i</span>") &&
           !strstr(b.data, "onclick") && !strstr(b.data, "<b>"));
    clear(&b);
    json_object_put(person);
#endif
}

static bool contains(bare_str body, const char *needle)
{
    return body.data && memmem(body.data, body.len, needle, strlen(needle)) != NULL;
}

/* A raw connection for fixtures that write around the app, like another process would. */
static sqlite3 *chat_db(const app_state *app)
{
    sqlite3 *db = NULL;
    if (sqlite3_open_v2(app->database_path, &db, SQLITE_OPEN_READWRITE | SQLITE_OPEN_NOMUTEX, NULL) != SQLITE_OK ||
        sqlite3_exec(db, "PRAGMA foreign_keys=ON", NULL, NULL, NULL) != SQLITE_OK) {
        sqlite3_close(db);
        return NULL;
    }
    sqlite3_busy_timeout(db, 4500);
    return db;
}

static void chat_close(sqlite3 *db) { sqlite3_close_v2(db); }

#include "klipy_test.inc"

static void silent_system_replies(const app_state *state)
{
    bare_tx *tx = NULL;
    sqlite3 *db = db_begin(state, true, &tx);
    assert(db && run_sql(db,"INSERT INTO channels(workspace_id,name,kind,created_by) VALUES(1,'quiet-thread','public',1)",""));
    Id channel = sqlite3_last_insert_rowid(db);
    assert(run_sql(db,"INSERT INTO channel_members(channel_id,user_id) VALUES(?1,1),(?1,2)","i",channel));
    assert(run_sql(db,"INSERT INTO messages(channel_id,user_id,body) VALUES(?,1,'Call thread')","i",channel));
    Id thread = sqlite3_last_insert_rowid(db);
    const Actor reader = {.id=1}, sender = {.id=2};
    Context sending = {.db=db,.tx=tx,.workspace=1,.channel=channel,.role="member",.actor=&sender};
    Id recording = insert_message_event(&sending,"Call recording",0,thread,"recording-test","call_recording");
    assert(recording && !number(db,"SELECT count(*) FROM activity WHERE message_id=?","i",recording));
    Id unread = activity_count(db,reader.id);
    assert(run_sql(db,"INSERT INTO activity(user_id,message_id,reason) VALUES(1,?,2)","i",recording));
    Id legacy = sqlite3_last_insert_rowid(db);
    assert(activity_count(db,reader.id)==unread);
    Json *notification = push_activity_rows(db,reader.id,legacy-1,time(NULL),true);
    assert(json_object_array_length(notification)==0);
    json_object_put(notification);

    const Context viewing = {.db=db,.workspace=1,.channel=channel,.role="owner",.actor=&reader};
    Json *list = json_object_new_object();
    workspace_threads(&viewing,list,0,0,0,"unread",channel);
    assert(json_object_array_length(item(list,"messages"))==0);
    json_object_put(list);

    Id reply = insert_message(&sending,"A teammate replied",0,thread,"message-test");
    assert(reply && activity_count(db,reader.id)==unread+1);
    list = json_object_new_object();
    workspace_threads(&viewing,list,0,0,0,"unread",channel);
    assert(val(json_object_array_get_idx(item(list,"messages"),0),"latest_reply")==reply);
    json_object_put(list);
    db_end(tx,false);
}

/* A write runs a peer's own queries again only when that user's version moved, and publishes
 * the same frame /changes returns. A revoked session still closes the live channel. */
static void live_scope(const app_state *state)
{
    sqlite3 *db = chat_db(state), *writer = chat_db(state);
    assert(sqlite3_exec(writer,
        "INSERT INTO organizations VALUES(2,'Elsewhere');"
        "INSERT INTO workspaces(id,org_id,name,slug) VALUES(2,2,'Elsewhere','elsewhere');"
        "INSERT INTO members(workspace_id,user_id,role,seen) VALUES(2,6,'member',0);"
        "INSERT INTO channels(id,workspace_id,name,topic,kind,created_by) VALUES(90,2,'lobby','','public',6);"
        "INSERT INTO channel_members(channel_id,user_id,manager) VALUES(90,6,0);"
        "INSERT INTO sessions VALUES('live-1',1,'x',unixepoch()+60),('live-5',5,'x',unixepoch()+60),"
        "('live-6',6,'x',unixepoch()+60);", NULL, NULL, NULL) == SQLITE_OK);
    /* User 1 watches channel 1; user 5 is in workspace 1 but not channel 1; user 6 is elsewhere. */
    LivePeer *one = peer_new(1, 1, "live-1", ""), *five = peer_new(1, 5, "live-5", ""),
             *six = peer_new(2, 6, "live-6", "");
    assert(one && five && six);
    atomic_store(&one->watch, 1);
    atomic_store(&five->watch, 2);
    atomic_store(&six->watch, 90);
    one->next = five;
    five->next = six;
    Worker w = {.db = db};
    live_tick(&w, one, time(NULL));
    for (LivePeer *p = one; p; p = p->next) {
        assert(p->refreshes == 1 && strstr(p->frame, "\"cursor\""));
        p->frame[0] = 0;
    }

    assert(run_sql(writer, "INSERT INTO messages(channel_id,user_id,body) VALUES(1,2,'Live scope')", ""));
    live_tick(&w, one, time(NULL));
    assert(one->refreshes == 1 && five->refreshes == 1 && six->refreshes == 1);
    assert(!five->frame[0] && !six->frame[0]);
    const Actor actor = {.id = 1};
    const Context c = {.db = writer, .actor = &actor, .workspace = 1, .role = "owner"};
    Json *expected = workspace_update(&c, 1);
    assert(expected && !strcmp(one->frame, json_object_to_json_string_ext(expected, JSON_C_TO_STRING_PLAIN)));
    json_object_put(expected);

    assert(run_sql(writer, "INSERT INTO channel_reads VALUES(2,5,5)", ""));
    live_tick(&w, one, time(NULL));
    assert(one->refreshes == 1 && five->refreshes == 2 && six->refreshes == 1);

    assert(run_sql(writer, "DELETE FROM sessions WHERE token='live-1'", ""));
    live_tick(&w, one, time(NULL));
    assert(one->denied && !strcmp(one->frame, "{\"access\":401}") && six->refreshes == 1);

    purge(&one, true);
    chat_close(db);
    chat_close(writer);
    worker_close(&w);
}

/* Attachments stored in the database before object storage exceed bare's 4 MiB value cap and still read. */
static void legacy_attachment(const app_state *state)
{
    const size_t size = 5u << 20;
    char *data = calloc(1, size);
    sqlite3 *raw = chat_db(state);
    assert(data && raw);
    data[size - 1] = 'x';
    assert(run_sql(raw, "INSERT INTO files(message_id,user_id,name,mime,size,data) VALUES(1,2,'old.bin','text/plain',?,?)",
                   "ib", (Id)size, (bare_str){data, size}));
    Id file = sqlite3_last_insert_rowid(raw);
    chat_close(raw);
    app_state spool = *state;
    spool.spool_directory = "/tmp";
    bare_tx *tx;
    sqlite3 *db = db_begin(state, false, &tx);
    int fd = storage_read(&spool, NULL, "", 0, size, db, file);
    db_end(tx, false);
    char last = 0;
    assert(fd >= 0 && lseek(fd, -1, SEEK_END) == (off_t)size - 1 && read(fd, &last, 1) == 1 && last == 'x');
    close(fd);
    free(data);
}

static void inactive_members(const app_state *state)
{
    sqlite3 *db=chat_db(state);
    assert(db && sqlite3_exec(db,
        "UPDATE members SET seen=0 WHERE workspace_id=1 AND user_id IN (1,2,3,4);"
        "UPDATE members SET role='admin' WHERE workspace_id=1 AND user_id=3;"
        "UPDATE members SET role='guest' WHERE workspace_id=1 AND user_id=4;"
        "INSERT INTO members(workspace_id,user_id,role) VALUES(2,2,'member');"
        "INSERT INTO channel_members(channel_id,user_id,manager) VALUES(90,2,0);"
        "INSERT INTO user_groups VALUES(2,2,'elsewhere');"
        "INSERT INTO group_members VALUES(2,2);",NULL,NULL,NULL)==SQLITE_OK);
    remove_inactive_members(state);
    assert(number(db,"SELECT count(*) FROM members WHERE workspace_id=1", "")==6);
    assert(run_sql(db,"UPDATE workspaces SET inactive_member_days=1,inactive_member_since=unixepoch() WHERE id=1",""));
    remove_inactive_members(state);
    assert(number(db,"SELECT count(*) FROM members WHERE workspace_id=1", "")==6);

    assert(run_sql(db,"UPDATE workspaces SET inactive_member_since=unixepoch()-90000 WHERE id=1",""));
    remove_inactive_members(state);
    remove_inactive_members(state);
    assert(number(db,"SELECT count(*) FROM members WHERE workspace_id=1 AND user_id IN (1,3,5,6)", "")==4);
    assert(number(db,"SELECT count(*) FROM members WHERE workspace_id=1 AND user_id IN (2,4)", "")==0);
    assert(number(db,"SELECT count(*) FROM channel_members WHERE channel_id=1 AND user_id=2", "")==0);
    assert(number(db,"SELECT count(*) FROM group_members WHERE group_id=1 AND user_id IN (2,4)", "")==0);
    assert(number(db,"SELECT count(*) FROM members WHERE workspace_id=2 AND user_id=2", "")==1);
    assert(number(db,"SELECT count(*) FROM channel_members WHERE channel_id=90 AND user_id=2", "")==1);
    assert(number(db,"SELECT count(*) FROM group_members WHERE group_id=2 AND user_id=2", "")==1);
    assert(number(db,"SELECT count(*) FROM messages WHERE id=1 AND user_id=2", "")==1);
    assert(number(db,"SELECT count(*) FROM audit WHERE workspace_id=1 AND action='member.inactive_removed'", "")==2);
    chat_close(db);
}

static void channel_automation_feeds(const app_state *state)
{
    Feed *feed=calloc(1,sizeof(*feed));
    assert(feed);
    assert(!parse_feed(feed,BARE_STR("<!DOCTYPE rss [<!ENTITY x 'external'>]>"
        "<rss><channel><title>&x;</title></channel></rss>")));
    memset(feed,0,sizeof(*feed));
    assert(parse_feed(feed,BARE_STR("<rss version='2.0'><channel><title>Build &amp; test</title>"
        "<item><guid>item-1</guid><title>First item</title><link>https://example.com/1</link></item>"
        "</channel></rss>")));
    assert(feed->count==1 && !strcmp(feed->title,"Build & test"));

    bare_tx *tx;
    sqlite3 *db=db_begin(state,true,&tx);
    assert(db && run_sql(db,"INSERT INTO channel_feeds(channel_id,created_by,url,job_id) "
        "VALUES(1,1,'https://example.com/feed',123)",""));
    Id feed_id=sqlite3_last_insert_rowid(db), now=time(NULL);
    Json *list=feed_job_rows(db,feed_id,123);
    assert(list && feed_job_finish(db,json_object_array_get_idx(list,0),feed,"https://example.com/feed",now));
    json_object_put(list);
    assert(number(db,"SELECT count(*) FROM messages WHERE original_author='RSS Feeds'","")==0);
    assert(number(db,"SELECT count(*) FROM channel_feed_entries WHERE feed_id=?","i",feed_id)==1);

    memset(feed,0,sizeof(*feed));
    assert(parse_feed(feed,BARE_STR("<feed xmlns='http://www.w3.org/2005/Atom'><title>Releases</title>"
        "<entry><id>item-2</id><title>Second item</title><link rel='self' href='/skip'/>"
        "<link href='/2?x=1&amp;y=2'/></entry><entry><id>item-1</id><title>First item</title>"
        "<link href='/1'/></entry><entry><id>invalid</id><link href='javascript:invalid'/></entry></feed>")));
    assert(feed->count==3 && !strcmp(feed->entries[0].link,"/2?x=1&y=2"));
    assert(run_sql(db,"UPDATE channel_feeds SET job_id=124 WHERE id=?","i",feed_id));
    list=feed_job_rows(db,feed_id,124);
    Json *row=list ? json_object_array_get_idx(list,0) : NULL;
    assert(row && feed_job_finish(db,row,feed,"https://example.com/feed",now));
    assert(feed_job_finish(db,row,feed,"https://example.com/feed",now));
    json_object_put(list);
    assert(number(db,"SELECT count(*) FROM messages WHERE original_author='RSS Feeds' "
        "AND body LIKE '%https://example.com/2?x=1&y=2'","")==1);
    assert(number(db,"SELECT count(*) FROM channel_feed_entries WHERE feed_id=?","i",feed_id)==2);
    assert(run_sql(db,"DELETE FROM channel_feeds WHERE id=?","i",feed_id));
    assert(number(db,"SELECT count(*) FROM channel_feed_entries WHERE feed_id=?","i",feed_id)==0);
    assert(db_end(tx,true));
    free(feed);
}

static void channel_automation_reminders(const app_state *state)
{
    const char *repeat="", *zone="Europe/Zurich";
    char text[]="Keep the wall time every day at 02:30";
    Id wall=-1, spring=timegm(&(struct tm){.tm_year=126,.tm_mon=2,.tm_mday=28,.tm_hour=18});
    Id first=reminder_due(text,spring,zone,&repeat,&wall);
    assert(first==spring+7*3600+1800 && wall==9000 && !strcmp(repeat,"daily"));
    assert(recurring_due(repeat,zone,first,wall,first)==first+23*3600);
    char tomorrow[]="Check the queue tomorrow at 9am";
    repeat="";
    wall=-1;
    assert(reminder_due(tomorrow,spring,zone,&repeat,&wall)==spring+13*3600);
    assert(!strcmp(tomorrow,"Check the queue"));
    char default_clock[]="Anton's msg tomorrow";
    assert(reminder_due(default_clock,spring,zone,&repeat,&wall)==spring+13*3600);
    assert(!strcmp(default_clock,"Anton's msg"));
    char weekdays[]="\"Standup time @here: pls post in 🧵\" every working day at 9am";
    assert(reminder_due(weekdays,spring,zone,&repeat,&wall)==spring+37*3600);
    assert(!strcmp(repeat,"weekdays") && wall==9*3600);

    Id now=time(NULL);
    sqlite3 *db=chat_db(state);
    assert(db && official_app_enabled(db,1,1,"reminders"));
    assert(run_sql(db,"INSERT INTO channel_reminders(channel_id,created_by,body,due,repeat,timezone,wall_seconds) "
        "VALUES(1,1,'Durable reminder',?, 'daily','UTC',?)","ii",now-1,(now-1)%86400));
    Id id=sqlite3_last_insert_rowid(db);
    official_automation_schedule(state,now);
    official_automation_schedule(state,now);
    Id job_id=number(db,"SELECT job_id FROM channel_reminders WHERE id=?","i",id);
    bare_job job={.id=job_id};
    snprintf(job.payload,sizeof(job.payload),"reminder:%lld",id);
    assert(job_id>0 && number(db,"SELECT count(*) FROM bare_jobs WHERE kind='channel_automation' AND payload=?", "s",job.payload)==1);
    assert(official_automation_job((void *)state,&job,NULL)==BARE_OK);
    assert(official_automation_job((void *)state,&job,NULL)==BARE_OK);
    assert(number(db,"SELECT count(*) FROM messages WHERE original_author='Reminders' AND body='Durable reminder'","")==1);
    assert(number(db,"SELECT due FROM channel_reminders WHERE id=? AND job_id IS NULL","i",id)==now-1+86400);
    assert(run_sql(db,"INSERT INTO channel_reminders(channel_id,created_by,body,due,repeat,timezone,wall_seconds,personal) "
        "VALUES(1,1,'Private reminder',?,'','UTC',?,1)","ii",now-1,(now-1)%86400));
    Id personal=sqlite3_last_insert_rowid(db);
    assert(run_sql(db,"INSERT INTO channel_reminder_disables VALUES(1)",""));
    assert(!official_app_enabled(db,1,1,"reminders"));
    assert(number(db,"SELECT count(*) FROM channel_reminders WHERE id=?","i",id)==0);
    official_automation_schedule(state,now);
    job.id=number(db,"SELECT job_id FROM channel_reminders WHERE id=?","i",personal);
    snprintf(job.payload,sizeof(job.payload),"reminder:%lld",personal);
    assert(job.id>0 && official_automation_job((void *)state,&job,NULL)==BARE_OK);
    Id inbox=number(db,"SELECT id FROM channels WHERE workspace_id=1 AND reminder_owner=1","");
    assert(inbox>0 && !channel_access(db,inbox,2,NULL,NULL));
    assert(number(db,"SELECT count(*) FROM messages WHERE body='Private reminder' AND channel_id=?","i",inbox)==1);
    assert(number(db,"SELECT count(*) FROM activity a JOIN messages m ON m.id=a.message_id "
                     "WHERE m.channel_id=? AND a.user_id=1 AND a.reason=3","i",inbox)==1);
    assert(run_sql(db,"DELETE FROM channel_reminder_disables WHERE channel_id=1",""));
    assert(run_sql(db,"DELETE FROM channels WHERE id=?","i",inbox));
    chat_close(db);
}

int main(void)
{
    alarm(60); /* A parser that stops advancing fails the run instead of hanging it. */
    untrusted_text();
    escaped_markup();
    Json *unicode = read_json(BARE_STR("{\"status\":\"réunion ✍️ 🎧\"}"));
    assert(unicode && !strcmp(str(unicode, "status"), "réunion ✍️ 🎧"));
    json_object_put(unicode);
    assert(!read_json(BARE_STR("{\"status\":\"\xc0\xaf\"}")));
    assert(!read_json(BARE_STR("{\"status\":\"\xed\xa0\x80\"}")));
    assert(!read_json(BARE_STR("{\"status\":\"\xf4\x90\x80\x80\"}")));
    assert(!read_json(BARE_STR("{\"status\":\"\xf0\x9f")));

    /* ECDSA signatures differ per signing, so equal headers mean the JWT was reused. */
    char vapid_file[] = "/tmp/chat-vapid.XXXXXX", jwt[800], jwt_again[800];
    FILE *pem = fdopen(mkstemp(vapid_file), "w");
    EVP_PKEY *pair = EVP_EC_gen("prime256v1");
    assert(pem && pair && PEM_write_PrivateKey(pem, pair, NULL, NULL, 0, NULL, NULL) == 1);
    fclose(pem);
    EVP_PKEY_free(pair);
    assert(setenv("CHAT_VAPID_KEY_FILE", vapid_file, 1) == 0);
    assert(vapid("https://fcm.googleapis.com", jwt) && vapid("https://fcm.googleapis.com", jwt_again) &&
           !strcmp(jwt, jwt_again));
    assert(vapid("https://updates.push.services.mozilla.com", jwt_again) && strcmp(jwt, jwt_again));
    assert(setenv("CHAT_VAPID_KEY_FILE", "/nonexistent/vapid.pem", 1) == 0);
    assert(!vapid("https://fcm.googleapis.com", jwt_again) && !push_configured());
    unlink(vapid_file);
    assert(unsetenv("CHAT_VAPID_KEY_FILE") == 0);

    char path[] = "/tmp/chat-test.XXXXXX";
    int file = mkstemp(path);
    assert(file >= 0);
    close(file);
    app_state state = {.database_path = path};
    assert(bare_db_open(&(bare_db_options){.path = path}, &state.db) == BARE_OK);
    assert(bare_db_migrate(state.db, app_migrations, app_migration_count, BARE_MIGRATE_APPLY, NULL, NULL) ==
           BARE_OK);
    assert(chat_seed(&state) == BARE_OK);
    assert(chat_seed(&state) == BARE_OK);
    legacy_attachment(&state);
    klipy_flows(&state);
    const bare_app app = app_routes(&state);
    assert(bare_app_check(&app) == BARE_OK);
    bare_test_response out;
    bare_test_input input = {.method = BARE_GET, .target = "/health/ready"};
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 200 && contains(out.body, "ready"));
    bare_test_response_destroy(&out);

    input.target = "/w/1/state";
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 401);
    bare_test_response_destroy(&out);
#ifdef APP_HTML
    input.target = "/login";
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 200 &&
           contains(out.body, "Welcome back."));
    bare_test_response_destroy(&out);
    assert(setenv("CHAT_DEMO", "1", 1) == 0);
    input.target = "/";
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 303);
    bare_str cookie = bare_test_header(&out, "Set-Cookie");
    assert(cookie.len >= 70 && contains(cookie, "chat="));
    char session[71];
    snprintf(session, sizeof(session), "%.*s", 70, cookie.data);
    bare_test_response_destroy(&out);
    const bare_header headers[] = {{"Cookie", session}};
    input.headers = headers;
    input.header_count = 1;
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 200 &&
           contains(out.body, "csrf-token"));
    bare_test_response_destroy(&out);
    input.target = "/w/1/state?presence=0";
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 200 &&
           contains(out.body, "design-team"));
    Json *workspace = read_json(out.body);
    Id viewer = val(item(workspace,"me"),"id");
    json_object_put(workspace);
    bare_test_response_destroy(&out);
    sqlite3 *presence_db = chat_db(&state);
    assert(presence_db && viewer && run_sql(presence_db,
        "UPDATE members SET seen=0 WHERE workspace_id=1 AND user_id=?","i",viewer));
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 200);
    workspace = read_json(out.body);
    assert(val(item(workspace,"me"),"seen") == 0);
    json_object_put(workspace);
    bare_test_response_destroy(&out);
    input.target = "/w/1/state";
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 200);
    workspace = read_json(out.body);
    assert(val(item(workspace,"me"),"seen") >= (Id)time(NULL) - 60);
    json_object_put(workspace);
    chat_close(presence_db);
    bare_test_response_destroy(&out);
    input.target = "/w/1/c/1/messages/send";
    input.method = BARE_POST;
    input.body = BARE_STR("{\"body\":\"CSRF must be present\"}");
    assert(bare_test_request(&app, &input, &out) == BARE_OK && out.code == 403);
    bare_test_response_destroy(&out);
#endif
    silent_system_replies(&state);
    live_scope(&state);
    inactive_members(&state);
    channel_automation_feeds(&state);
    channel_automation_reminders(&state);
    assert(bare_db_close(state.db) == BARE_OK);
    unlink(path);
    return 0;
}
