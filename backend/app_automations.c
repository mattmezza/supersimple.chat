#include "chat.h"
#include "bare_http_client.h"
#include "bare_jobs.h"
#include <ctype.h>
#include <expat.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

enum { FEED_BYTES = 1024 * 1024, FEED_MAX_ITEMS = 200, FEED_INTERVAL = 600 };
static const char rss_app[]="rss", reminder_app[]="reminders";
static bool app_is_feed(const char *app) { return !strcmp(app,rss_app); }

typedef struct {
    char key[2049], title[401], link[2049];
} FeedItem;

typedef struct {
    FeedItem entries[FEED_MAX_ITEMS], current;
    char title[401], *field;
    size_t field_cap, field_len, count;
    unsigned depth, item_depth, field_depth, channel_depth;
    bool has_channel, field_full;
    enum { NO_FEED, RSS, RDF, ATOM } format;
    XML_Parser parser;
} Feed;

static const char *xml_local(const char *tag)
{
    const char *separator=strrchr(tag,'|');
    return separator ? separator+1 : tag;
}

static void collect_field(Feed *feed,char *field,size_t capacity)
{
    if (*field) return;
    feed->field=field;
    feed->field_depth=feed->depth;
    feed->field_cap=capacity;
    feed->field_len=0;
    feed->field_full=false;
}

static void XMLCALL feed_start(void *data,const char *tag,const char **attributes)
{
    Feed *feed=data;
    const char *name=xml_local(tag);
    if (++feed->depth>48) {
        XML_StopParser(feed->parser,XML_FALSE);
        return;
    }
    if (feed->depth==1) {
        if (!strcmp(name,"rss")) feed->format=RSS;
        if (!strcmp(name,"RDF")) feed->format=RDF;
        if (!strcmp(name,"feed")) feed->format=ATOM;
        if (!feed->format) XML_StopParser(feed->parser,XML_FALSE);
        return;
    }
    if (feed->depth==2 && feed->format!=ATOM && !strcmp(name,"channel")) {
        feed->has_channel=true;
        feed->channel_depth=2;
        return;
    }
    unsigned item_level=feed->format==RSS ? (feed->channel_depth ? 3 : 0) : 2;
    if (feed->depth==item_level && !strcmp(name,feed->format==ATOM ? "entry" : "item")) {
        if (feed->count<FEED_MAX_ITEMS) {
            feed->item_depth=feed->depth;
            feed->current=(FeedItem){0};
        }
        return;
    }
    if (!feed->item_depth) {
        unsigned title_level=feed->format==ATOM ? 2 : (feed->channel_depth ? 3 : 0);
        if (feed->depth==title_level && !strcmp(name,"title"))
            collect_field(feed,feed->title,sizeof(feed->title));
        return;
    }
    if (feed->depth!=feed->item_depth+1) return;
    FeedItem *entry=&feed->current;
    if (!strcmp(name,"title"))
        collect_field(feed,entry->title,sizeof(entry->title));
    else if (!strcmp(name,feed->format==ATOM ? "id" : "guid"))
        collect_field(feed,entry->key,sizeof(entry->key));
    else if (!strcmp(name,"link") && !*entry->link) {
        if (feed->format!=ATOM) {
            collect_field(feed,entry->link,sizeof(entry->link));
            return;
        }
        const char *href="", *rel="";
        for (;*attributes;attributes+=2) {
            if (!strcmp(*attributes,"href")) href=attributes[1];
            if (!strcmp(*attributes,"rel")) rel=attributes[1];
        }
        if ((!*rel || !strcmp(rel,"alternate")) && strlen(href)<sizeof(entry->link))
            memcpy(entry->link,href,strlen(href)+1);
    }
}

static void XMLCALL feed_text(void *data,const char *text,int length)
{
    Feed *feed=data;
    if (!feed->field || feed->field_full) return;
    size_t size=(size_t)length, space=feed->field_cap-feed->field_len-1;
    if (size>space) {
        feed->field_full=true;
        size=space;
        while (size && ((unsigned char)text[size]&0xc0)==0x80) size--;
    }
    memcpy(feed->field+feed->field_len,text,size);
    feed->field_len+=size;
    feed->field[feed->field_len]=0;
}

static void clean_space(char *text)
{
    char *output=text;
    bool space=false;
    for (const unsigned char *p=(const unsigned char *)text;*p;p++) {
        if (isspace(*p)) space=true;
        else {
            if (space && output!=text) *output++=' ';
            *output++=(char)*p;
            space=false;
        }
    }
    *output=0;
}

static void XMLCALL feed_end(void *data,const char *tag)
{
    (void)tag;
    Feed *feed=data;
    if (feed->field && feed->field_depth==feed->depth) {
        if (feed->field_full && (feed->field==feed->current.link || feed->field==feed->current.key)) *feed->field=0;
        else clean_space(feed->field);
        feed->field=NULL;
    }
    if (feed->item_depth==feed->depth) {
        if (*feed->current.title || *feed->current.link)
            feed->entries[feed->count++]=feed->current;
        feed->item_depth=0;
    }
    if (feed->channel_depth==feed->depth) feed->channel_depth=0;
    feed->depth--;
}

static void XMLCALL feed_doctype(void *data,const char *name,const char *system_id,const char *public_id,int internal)
{
    (void)name; (void)system_id; (void)public_id; (void)internal;
    Feed *feed=data;
    XML_StopParser(feed->parser,XML_FALSE);
}

static bool parse_feed(Feed *feed,bare_str xml)
{
    feed->parser=XML_ParserCreateNS(NULL,'|');
    if (!feed->parser) return false;
    XML_SetUserData(feed->parser,feed);
    XML_SetElementHandler(feed->parser,feed_start,feed_end);
    XML_SetCharacterDataHandler(feed->parser,feed_text);
    XML_SetStartDoctypeDeclHandler(feed->parser,feed_doctype);
    bool parsed=XML_Parse(feed->parser,xml.data,(int)xml.len,XML_TRUE)==XML_STATUS_OK &&
        (feed->format==ATOM || feed->has_channel);
    XML_ParserFree(feed->parser);
    return parsed;
}

static bool normalize_url(const char *url,const char *base,char out[2049])
{
    if (!*url || strlen(url)>2048 || strpbrk(url,"\\<>\r\n\t")) return false;
    CURLU *parts=curl_url();
    char *result=NULL, *port=NULL;
    bool valid=parts && (!base || curl_url_set(parts,CURLUPART_URL,base,CURLU_DISALLOW_USER)==CURLUE_OK) &&
        (base || public_url(url)) &&
        curl_url_set(parts,CURLUPART_URL,url,CURLU_DISALLOW_USER)==CURLUE_OK &&
        curl_url_set(parts,CURLUPART_FRAGMENT,NULL,0)==CURLUE_OK &&
        curl_url_get(parts,CURLUPART_URL,&result,CURLU_NO_DEFAULT_PORT)==CURLUE_OK && public_url(result) &&
        curl_url_get(parts,CURLUPART_PORT,&port,CURLU_NO_DEFAULT_PORT)==CURLUE_NO_PORT;
    if (valid) memcpy(out,result,strlen(result)+1);
    curl_free(port);
    curl_free(result);
    curl_url_cleanup(parts);
    return valid;
}

static bool automation_live(sqlite3 *db,Id workspace,Id channel,const char *app)
{
    return official_app_enabled(db,workspace,channel,app);
}

static bool automation_message(sqlite3 *db,Id workspace,Id channel,const char *app,const char *body,const char *source,Id actor)
{
    const char *author=app_is_feed(app) ? "RSS Feeds" : "Reminders";
    if (!run_sql(db,"INSERT INTO messages(channel_id,official_app,original_author,body,source_body) VALUES(?,?,?,?,?)",
        "issss",channel,app,author,body,source)) return false;
    Id message=sqlite3_last_insert_rowid(db);
    return (!strstr(body,"://") || save_message_links(db,message,body)) &&
        activity_message_as(db,workspace,message,false,actor);
}

static bool feed_publish(sqlite3 *db,Json *row,Feed *feed,const char *url)
{
    Id id=val(row,"id"), channel=val(row,"channel_id"), workspace=val(row,"workspace_id");
    /* The initial fetch records the existing items so they do not flood the channel. */
    bool publish=flag(row,"initialized");
    for (size_t n=feed->count;n>0;n--) {
        FeedItem *entry=&feed->entries[n-1];
        char digest[65], link[2049]="";
        normalize_url(entry->link,url,link);
        if (!*entry->title && !*link) continue;
        const char *key=*entry->key ? entry->key : *link ? link : entry->title;
        sha(key,digest);
        if (!run_sql(db,"INSERT OR IGNORE INTO channel_feed_entries(feed_id,digest) VALUES(?,?)","is",id,digest))
            return false;
        if (!publish || !sqlite3_changes(db)) continue;
        /* Feed titles are plain external text. Render them without formatting or mentions. */
        for (char *p=entry->title;*p;p++) if (*p=='`') *p='\'';
        Buffer body={0};
        if (*entry->title) buf(&body,"`%s`",entry->title);
        if (*link) buf(&body,"%s%s",body.len ? "\n" : "",link);
        bool sent=!body.failed && body.len && automation_message(db,workspace,channel,rss_app,body.data,"",0);
        clear(&body);
        if (!sent) return false;
    }
    return true;
}

static Json *feed_job_rows(sqlite3 *db,Id id,Id job_id)
{
    return rows(db,"SELECT f.*,c.workspace_id FROM channel_feeds f JOIN channels c ON c.id=f.channel_id "
        "WHERE f.id=? AND f.job_id=?","ii",id,job_id);
}

static bool feed_job_finish(sqlite3 *db,Json *row,Feed *feed,const char *url,Id now)
{
    Id id=val(row,"id");
    if (!feed) {
        Id failures=val(row,"failures");
        Id delay=failures>=4 ? 3600 : 300LL<<failures;
        return run_sql(db,"UPDATE channel_feeds SET failures=min(failures+1,5),due=?,job_id=NULL WHERE id=?",
            "ii",now+delay,id);
    }
    return feed_publish(db,row,feed,url) &&
        run_sql(db,"UPDATE channel_feeds SET initialized=1,failures=0,title=?,due=?,job_id=NULL WHERE id=?",
            "sii",feed->title,now+FEED_INTERVAL,id);
}

static bool feed_can_post(sqlite3 *db,Json *row)
{
    Id workspace=val(row,"workspace_id"), channel=val(row,"channel_id");
    return automation_live(db,workspace,channel,rss_app) && channel_post_allowed(db,channel,0);
}

static bare_status run_feed(const app_state *app,Id id,Id job_id)
{
    bare_tx *tx;
    sqlite3 *db=db_begin(app,false,&tx);
    if (!db) return BARE_IO;
    Json *list=feed_job_rows(db,id,job_id);
    Json *row=list ? json_object_array_get_idx(list,0) : NULL;
    char url[2049]="";
    if (row && feed_can_post(db,row)) snprintf(url,sizeof(url),"%s",str(row,"url"));
    db_end(tx,false);
    bool follow=list!=NULL;
    json_object_put(list);
    if (!follow || !*url) return follow ? BARE_OK : BARE_IO;

    char *body=malloc(FEED_BYTES);
    Feed *feed=calloc(1,sizeof(*feed));
    if (!body || !feed) {
        free(body);
        free(feed);
        return BARE_IO;
    }
    const bare_public_request request={.method=BARE_GET,.url=url,.buffer=body,.max_bytes=FEED_BYTES,
        .connect_ms=1000,.timeout_ms=5000,.max_redirects=3,.user_agent="Super Simple Chat RSS Feeds"};
    bare_public_response response;
    bool fetched=bare_public_fetch(&request,&response)==BARE_OK && response.status==200 && parse_feed(feed,response.body);
    free(body);

    /* A feed removal or permission change may have raced the network request. */
    db=db_begin(app,true,&tx);
    if (!db) { free(feed); return BARE_IO; }
    list=feed_job_rows(db,id,job_id);
    row=list ? json_object_array_get_idx(list,0) : NULL;
    bool finished=list && (!row || !feed_can_post(db,row) ||
        feed_job_finish(db,row,fetched ? feed : NULL,response.url,time(NULL)));
    json_object_put(list);
    free(feed);
    return db_end(tx,finished) ? BARE_OK : BARE_IO;
}

static int in_zone(const char *zone,Id when)
{
    int offset=0;
    zone_offset(zone,when,&offset);
    return offset;
}

static Id local_time(const char *zone,Id when)
{
    return when+in_zone(zone,when);
}

static Id utc_time(const char *zone,Id wall_time)
{
    int before=in_zone(zone,wall_time-86400), after=in_zone(zone,wall_time+86400);
    Id first=wall_time-before, second=wall_time-after;
    if (first<second && local_time(zone,first)==wall_time) return first;
    if (local_time(zone,second)==wall_time) return second;
    /* Move a nonexistent local time forward by the spring transition. */
    return first;
}

static Id day_start(Id when)
{
    return when-when%86400;
}

static int week_day(Id midnight)
{
    return (int)((midnight/86400+4)%7);
}

static bool work_day(Id midnight)
{
    int day=week_day(midnight);
    return day>0 && day<6;
}

static Id recurring_due(const char *repeat,const char *zone,Id previous,Id wall_seconds,Id now)
{
    bool weekly=!strcmp(repeat,"weekly"), weekdays=!strcmp(repeat,"weekdays");
    Id day=day_start(local_time(zone,now)), origin=day_start(local_time(zone,previous));
    Id interval=weekly ? 7*86400 : 86400;
    if (weekly) day-=(day-origin)%interval;
    if (utc_time(zone,day+wall_seconds)<=now) day+=interval;
    if (weekdays) while (!work_day(day)) day+=86400;
    return utc_time(zone,day+wall_seconds);
}

static Id reminder_inbox(sqlite3 *db,Id workspace,Id recipient)
{
    if (!run_sql(db,"INSERT INTO channels(workspace_id,name,kind,created_by,reminder_owner) "
                 "VALUES(?1,printf('personal-reminders:%lld',?2),'dm',?2,?2) "
                 "ON CONFLICT(workspace_id,reminder_owner) WHERE reminder_owner IS NOT NULL DO NOTHING",
                 "ii",workspace,recipient)) return 0;
    Id channel=number(db,"SELECT id FROM channels WHERE workspace_id=? AND reminder_owner=?","ii",workspace,recipient);
    if (!channel || !run_sql(db,"INSERT OR IGNORE INTO channel_members(channel_id,user_id) VALUES(?,?)",
                             "ii",channel,recipient)) return 0;
    return channel;
}

static bool reminder_post(sqlite3 *db,Id workspace,Id channel,Id actor,const char *body,bool personal)
{
    if (personal) channel=reminder_inbox(db,workspace,actor);
    Buffer resolved={0};
    bool sent=channel && resolve_mentions(db,workspace,actor,body,&resolved) &&
        automation_message(db,workspace,channel,reminder_app,resolved.data ? resolved.data : body,
            resolved.data ? body : "",personal ? 0 : actor);
    clear(&resolved);
    return sent;
}

static bool reminder_job_finish(sqlite3 *db,Json *row,Id now)
{
    Id id=val(row,"id"), channel=val(row,"channel_id"), workspace=val(row,"workspace_id");
    Id author=val(row,"created_by"), scope=0;
    bool personal=flag(row,"personal");
    bool authorized=channel_access(db,channel,author,&scope,NULL) && scope==workspace &&
        channel_joined(db,channel,author) && (personal ||
        (automation_live(db,workspace,channel,reminder_app) && channel_post_allowed(db,channel,author)));
    const char *repeat=str(row,"repeat");
    if (authorized && !reminder_post(db,workspace,channel,author,str(row,"body"),personal)) return false;
    if (!authorized || !*repeat)
        return run_sql(db,"DELETE FROM channel_reminders WHERE id=?","i",id);
    Id next=recurring_due(repeat,str(row,"timezone"),val(row,"due"),val(row,"wall_seconds"),now);
    return run_sql(db,"UPDATE channel_reminders SET due=?,job_id=NULL WHERE id=?","ii",next,id);
}

static bare_status run_reminder(const app_state *app,Id id,Id job_id)
{
    bare_tx *tx;
    sqlite3 *db=db_begin(app,true,&tx);
    if (!db) return BARE_IO;
    Json *list=rows(db,"SELECT r.*,c.workspace_id FROM channel_reminders r JOIN channels c ON c.id=r.channel_id "
        "WHERE r.id=? AND r.job_id=?","ii",id,job_id);
    Json *row=list ? json_object_array_get_idx(list,0) : NULL;
    bool complete=list && (!row || reminder_job_finish(db,row,time(NULL)));
    json_object_put(list);
    return db_end(tx,complete) ? BARE_OK : BARE_IO;
}

bare_status official_automation_job(void *context,const bare_job *job,const bare_worker_control *control)
{
    (void)control;
    if (!strncmp(job->payload,"feed:",5)) return run_feed(context,integer(job->payload+5),job->id);
    if (!strncmp(job->payload,"reminder:",9)) return run_reminder(context,integer(job->payload+9),job->id);
    return BARE_INVALID;
}

/* Skip jobs already leased or waiting for a retry. */
#define AUTOMATION_QUEUE(kind, limit) \
    " AND NOT EXISTS(SELECT 1 FROM bare_jobs j WHERE j.id=a.job_id AND j.state IN ('pending','running') " \
    "AND j.kind='channel_automation' AND j.payload='" kind ":'||a.id) ORDER BY a.due,a.id LIMIT " limit

static Json *due_feeds(sqlite3 *db,Id now)
{
    return rows(db,"SELECT a.id FROM channel_feeds a JOIN channels c ON c.id=a.channel_id "
        "JOIN official_app_channels g ON g.channel_id=c.id AND g.workspace_id=c.workspace_id AND g.app_key='rss' "
        "WHERE a.due<=? AND c.archived IS NULL AND c.kind<>'dm' AND c.posting='everyone' "
        AUTOMATION_QUEUE("feed","2"),"i",now);
}

static Json *due_reminders(sqlite3 *db,Id now)
{
    return rows(db,"SELECT a.id FROM channel_reminders a JOIN channels c ON c.id=a.channel_id WHERE a.due<=? "
        "AND (a.personal OR (c.archived IS NULL AND NOT EXISTS(SELECT 1 FROM channel_reminder_disables d WHERE d.channel_id=c.id))) "
        AUTOMATION_QUEUE("reminder","16"),"i",now);
}

static bool queue_automations(bare_tx *tx,Json *entries,const char *kind,const char *record_job,size_t limit,Id now)
{
    if (!entries) return false;
    sqlite3 *db=bare_tx_sqlite(tx);
    for (size_t n=0;n<json_object_array_length(entries) && n<limit;n++) {
        Id id=val(json_object_array_get_idx(entries,n),"id");
        char key[40];
        snprintf(key,sizeof(key),"%s:%lld",kind,id);
        const bare_job_input job={.kind=BARE_STR("channel_automation"),.payload={key,strlen(key)},
            .locale=BARE_STR("en"),.available_at=now,.max_attempts=6};
        if (bare_job_enqueue(tx,&job)!=BARE_OK || !run_sql(db,record_job,"ii",sqlite3_last_insert_rowid(db),id))
            return false;
    }
    return true;
}

static size_t feed_slots(sqlite3 *db)
{
    Id active=number(db,"SELECT count(*) FROM (SELECT 1 FROM bare_jobs WHERE state IN ('pending','running') AND "
        "kind='channel_automation' AND substr(payload,1,5)='feed:' LIMIT 2)","");
    return active>=0 && active<2 ? (size_t)(2-active) : 0;
}

void official_automation_schedule(const app_state *app,Id now)
{
    bare_tx *tx;
    sqlite3 *db=db_begin(app,false,&tx);
    if (!db) return;
    static const char old_jobs[]="SELECT id FROM bare_jobs WHERE kind='channel_automation' "
        "AND state IN ('done','failed') AND available_at<? ORDER BY available_at,id LIMIT 200";
    Id cutoff=now-7*86400;
    bool prune=now%60<2 && number(db,old_jobs,"i",cutoff)>0;
    Json *feeds=feed_slots(db) ? due_feeds(db,now) : NULL, *reminders=due_reminders(db,now);
    bool due=(feeds && json_object_array_length(feeds)) || (reminders && json_object_array_length(reminders));
    json_object_put(feeds);
    json_object_put(reminders);
    db_end(tx,false);
    if ((!due && !prune) || !(db=db_begin(app,true,&tx))) return;

    size_t slots=feed_slots(db);
    feeds=slots ? due_feeds(db,now) : NULL;
    reminders=due_reminders(db,now);
    bool queued=queue_automations(tx,reminders,"reminder","UPDATE channel_reminders SET job_id=? WHERE id=?",16,now) &&
        (!slots || queue_automations(tx,feeds,"feed","UPDATE channel_feeds SET job_id=? WHERE id=?",slots,now));
    if (prune) {
        Buffer cleanup={0};
        buf(&cleanup,"DELETE FROM bare_jobs WHERE id IN (%s)",old_jobs);
        queued=queued && !cleanup.failed && run_sql(db,cleanup.data,"i",cutoff);
        clear(&cleanup);
    }
    json_object_put(feeds);
    json_object_put(reminders);
    db_end(tx,queued);
}

enum { FEEDS_PER_CHANNEL=20, REMINDERS_PER_CHANNEL=50, REMINDER_BODY_MAX=2000 };
static const char feed_help[]="Use /feed subscribe https://example.com/feed.xml, /feed list, or /feed remove <id>.";
static const char reminder_help[]="Try /remind me about the report tomorrow or /remind here \"Post updates in the thread\" "
    "every working day at 9am. Dates without a time use 9am in your time zone. "
    "Use /remind list or /remind remove <id> to manage reminders.";

typedef struct { int status; const char *text; } AutomationResult;

static void actor_zone(const Context *c,char out[97],Id now)
{
    sqlite3_stmt *s=sql(c->db,"SELECT coalesce(nullif(p.timezone,''),u.timezone) FROM users u "
        "LEFT JOIN user_preferences p ON p.user_id=u.id AND p.workspace_id=? WHERE u.id=?",
        "ii",c->workspace,c->actor->id);
    snprintf(out,97,"%s",s && sqlite3_step(s)==SQLITE_ROW ? col(s,0) : "");
    sqlite3_finalize(s);
    int offset;
    if (!zone_offset(out,now,&offset)) strcpy(out,"UTC");
}

static bool repeat_supported(const char *repeat)
{
    return !*repeat || !strcmp(repeat,"daily") || !strcmp(repeat,"weekdays") || !strcmp(repeat,"weekly");
}

static Json *automation_entries(const Context *c,const char *app,bool private_entries)
{
    bool manage=channel_manage(c);
    if (app_is_feed(app))
        return rows(c->db,"SELECT id,url,title,created_by,? AS can_remove,"
            "CASE WHEN failures>0 THEN 'error' WHEN initialized=1 THEN 'active' ELSE 'pending' END AS status "
            "FROM channel_feeds WHERE channel_id=? ORDER BY id","ii",(Id)manage,c->channel);
    return rows(c->db,"SELECT r.id,r.body,r.due,r.repeat,r.created_by,r.personal,?1 OR r.created_by=?2 AS can_remove "
        "FROM channel_reminders r JOIN channels ch ON ch.id=r.channel_id WHERE ch.workspace_id=?3 AND "
        "((r.channel_id=?4 AND r.personal=0) OR (?5 AND r.personal=1 AND r.created_by=?2)) ORDER BY r.due,r.id",
        "iiiii",(Id)manage,c->actor->id,c->workspace,c->channel,(Id)private_entries);
}

static bool automation_can_create(const Context *c,const char *app)
{
    return app_is_feed(app) ? channel_manage(c) && channel_post_allowed(c->db,c->channel,0) :
        channel_joined(c->db,c->channel,c->actor->id) && channel_post_allowed(c->db,c->channel,c->actor->id);
}

static AutomationResult add_feed(const Context *c,const char *address)
{
    if (!channel_manage(c)) return (AutomationResult){403,"Only a channel manager can subscribe to a feed."};
    if (!channel_post_allowed(c->db,c->channel,0))
        return (AutomationResult){403,"Allow everyone to post in this channel before subscribing to a feed."};
    char url[2049];
    if (!normalize_url(address,NULL,url))
        return (AutomationResult){422,"Enter a public RSS or Atom feed URL using HTTP or HTTPS."};
    if (number(c->db,"SELECT 1 FROM channel_feeds WHERE channel_id=? AND url=?","is",c->channel,url))
        return (AutomationResult){409,"This channel is already subscribed to that feed."};
    if (number(c->db,"SELECT count(*) FROM channel_feeds WHERE channel_id=?","i",c->channel)>=FEEDS_PER_CHANNEL)
        return (AutomationResult){422,"This channel has reached its feed limit."};
    if (!run_sql(c->db,"INSERT INTO channel_feeds(channel_id,created_by,url) VALUES(?,?,?)",
        "iis",c->channel,c->actor->id,url))
        return (AutomationResult){503,"Unable to subscribe to the feed."};
    return (AutomationResult){200,"Feed subscribed. New items will appear here after the first check."};
}

static AutomationResult add_reminder(const Context *c,const char *body,Id due,const char *repeat,Id wall_seconds,bool personal)
{
    if (!automation_can_create(c,reminder_app))
        return (AutomationResult){403,"Join the channel and make sure you can post to set a reminder."};
    if (!personal && number(c->db,"SELECT 1 FROM channels WHERE id=? AND kind='dm'","i",c->channel))
        return (AutomationResult){422,"Use /remind me to set a personal reminder, or open a channel to remind everyone there."};
    Id now=time(NULL);
    size_t length=strlen(body);
    if (!length || length>REMINDER_BODY_MAX || strspn(body," \t\n\r")==length ||
        due<=now || due>now+366*86400LL || !repeat_supported(repeat))
        return (AutomationResult){422,"Enter a reminder and choose a future time within one year."};
    char zone[97];
    actor_zone(c,zone,now);
    Id local=local_time(zone,due), midnight=day_start(local);
    if (wall_seconds<0) wall_seconds=local-midnight;
    if (!strcmp(repeat,"weekdays") && !work_day(midnight))
        return (AutomationResult){422,"Choose a weekday for a reminder that repeats on weekdays."};
    Id count=personal
        ? number(c->db,"SELECT count(*) FROM channel_reminders WHERE created_by=? AND personal=1","i",c->actor->id)
        : number(c->db,"SELECT count(*) FROM channel_reminders WHERE channel_id=? AND personal=0","i",c->channel);
    if (count>=REMINDERS_PER_CHANNEL)
        return (AutomationResult){422,personal ? "You have reached your personal reminder limit." : "This channel has reached its reminder limit."};
    if (!run_sql(c->db,"INSERT INTO channel_reminders(channel_id,created_by,body,due,repeat,timezone,wall_seconds,personal) "
        "VALUES(?,?,?,?,?,?,?,?)","iisissii",c->channel,c->actor->id,body,due,repeat,zone,wall_seconds,(Id)personal))
        return (AutomationResult){503,"Unable to set the reminder."};
    char date[32], confirmation[200];
    time_t wall=(time_t)local;
    struct tm when;
    if (!gmtime_r(&wall,&when) || !strftime(date,sizeof(date),"%a, %b %d at %H:%M",&when))
        return (AutomationResult){200,personal ? "Personal reminder set." : "Reminder set for this channel."};
    snprintf(confirmation,sizeof(confirmation),"%s %s (%s).",
             personal ? "I’ll send you a private reminder on" : "I’ll remind this channel on",date,zone);
    return (AutomationResult){200,request_string(c->req,(bare_str){confirmation,strlen(confirmation)})};
}

static AutomationResult remove_automation(const Context *c,const char *app,Id id,bool private_entries)
{
    bool feed=app_is_feed(app), manage=channel_manage(c);
    if (feed && !manage) return (AutomationResult){403,"Only a channel manager can remove a feed."};
    if (id<=0) return (AutomationResult){422,feed ? "Enter the feed ID from /feed list." :
        "Enter the reminder ID from /remind list."};
    bool removed=feed
        ? run_sql(c->db,"DELETE FROM channel_feeds WHERE channel_id=? AND id=?","ii",c->channel,id)
        : run_sql(c->db,"DELETE FROM channel_reminders WHERE id=?1 AND "
                  "((personal=0 AND channel_id=?2 AND (?3 OR created_by=?4)) OR "
                  "(personal=1 AND ?5 AND created_by=?4 AND channel_id IN (SELECT id FROM channels WHERE workspace_id=?6)))",
                  "iiiiii",id,c->channel,(Id)manage,c->actor->id,(Id)private_entries,c->workspace);
    if (!removed) return (AutomationResult){503,feed ? "Unable to remove the feed." : "Unable to remove the reminder."};
    if (!sqlite3_changes(c->db))
        return (AutomationResult){404,feed ? "Feed unavailable." : "Reminder unavailable."};
    return (AutomationResult){200,feed ? "Feed removed." : "Reminder removed."};
}

static const char *automation_string(Json *input,const char *key)
{
    Json *value=item(input,key);
    if (!json_object_is_type(value,json_type_string)) return "";
    const char *text=json_object_get_string(value);
    return strlen(text)==(size_t)json_object_get_string_len(value) ? text : "";
}

static Id automation_integer(Json *input,const char *key)
{
    Json *value=item(input,key);
    return json_object_is_type(value,json_type_int) ? json_object_get_int64(value) : 0;
}

bare_response *official_automation_config(bare_request *req)
{
    const char *app=param(req,"app");
    bool write=bare_request_method(req)==BARE_POST;
    Context c;
    if (!context_open(&c,req,write) || !c.channel ||
        (strcmp(app,rss_app) && strcmp(app,reminder_app)) || !automation_live(c.db,c.workspace,c.channel,app)) {
        context_close(&c);
        return problem(req,404,"Channel app unavailable.");
    }
    if (!channel_joined(c.db,c.channel,c.actor->id) && !channel_manage(&c)) {
        context_close(&c);
        return problem(req,403,"Join the channel to manage its apps.");
    }
    if (write) {
        Json *input=read_json(bare_request_body(req));
        const char *action=automation_string(input,"action");
        AutomationResult result={422,"Choose an app action."};
        if (!strcmp(action,"remove")) result=remove_automation(&c,app,automation_integer(input,"id"),false);
        if (!strcmp(action,"create")) {
            if (app_is_feed(app)) result=add_feed(&c,automation_string(input,"url"));
            else {
                Json *value=item(input,"repeat");
                const char *repeat=value ? automation_string(input,"repeat") : "";
                if (!value || (json_object_is_type(value,json_type_string) &&
                    (size_t)json_object_get_string_len(value)==strlen(repeat)))
                    result=add_reminder(&c,automation_string(input,"body"),automation_integer(input,"due"),repeat,-1,false);
            }
        }
        json_object_put(input);
        if (result.status!=200 || !context_commit(&c)) {
            context_close(&c);
            return problem(req,result.status==200 ? 503 : result.status,
                result.status==200 ? "Unable to save the changes." : result.text);
        }
    }
    Json *entries=automation_entries(&c,app,false);
    Json *out=entries ? json_object_new_object() : NULL;
    if (out) {
        for (size_t n=0;n<json_object_array_length(entries);n++) {
            Json *entry=json_object_array_get_idx(entries,n);
            add(entry,"can_remove",json_object_new_boolean(flag(entry,"can_remove")));
        }
        add(out,"entries",entries);
        add(out,"can_create",json_object_new_boolean(automation_can_create(&c,app)));
    } else json_object_put(entries);
    context_close(&c);
    return out ? reply(req,out,200) : problem(req,503,"Channel app configuration unavailable.");
}

static bool append_automation_command(const Context *c,const char *prefix,Json *options,
                                      const char *app,const char *command,const char *name,const char *hint)
{
    size_t count=json_object_array_length(options);
    if (count>=12 || strncmp(command,prefix,strlen(prefix)) || !automation_live(c->db,c->workspace,c->channel,app))
        return true;
    for (size_t n=0;n<count;n++) if (!strcmp(command,str(json_object_array_get_idx(options,n),"command"))) return true;
    Json *option=json_object_new_object();
    if (!option) return false;
    add_text(option,"command",command);
    add_text(option,"name",name);
    add_text(option,"hint",hint);
    if (!json_object_array_add(options,option)) return true;
    json_object_put(option);
    return false;
}

bool official_automation_commands(const Context *c,const char *prefix,Json *options)
{
    return options && append_automation_command(c,prefix,options,rss_app,"/feed","RSS Feeds","subscribe, list, or remove") &&
        append_automation_command(c,prefix,options,reminder_app,"/remind","Reminders","me or here, then what and when");
}

static const char *skip_space(const char *p)
{
    while (isspace((unsigned char)*p)) p++;
    return p;
}

static void trim_end(char *text)
{
    size_t length=strlen(text);
    while (length && isspace((unsigned char)text[length-1])) text[--length]=0;
}

static bool word(const char *text,const char *match)
{
    size_t length=strlen(match);
    return !strncasecmp(text,match,length) && (!text[length] || isspace((unsigned char)text[length]));
}

static bool reminder_clock(const char *text,Id *seconds)
{
    if (!isdigit((unsigned char)*text)) return false;
    char *end;
    Id hour=strtoll(text,&end,10), minute=0;
    if (*end==':') {
        const char *start=end+1;
        minute=strtoll(start,&end,10);
        if (end-start!=2 || !isdigit((unsigned char)start[0]) || !isdigit((unsigned char)start[1])) return false;
    }
    const char *suffix=skip_space(end);
    if (*suffix) {
        bool pm=!strcasecmp(suffix,"pm");
        if ((!pm && strcasecmp(suffix,"am")) || hour<1 || hour>12) return false;
        hour=hour%12+(pm ? 12 : 0);
    }
    if (hour<0 || hour>=24 || minute<0 || minute>=60) return false;
    *seconds=hour*3600+minute*60;
    return true;
}

static Id reminder_delay(const char *text)
{
    if (!isdigit((unsigned char)*text)) return 0;
    char *end;
    Id count=strtoll(text,&end,10);
    if (count<=0 || count>366*86400LL) return 0;
    const char *unit=skip_space(end);
    Id scale=0;
    if (!strcasecmp(unit,"s") || !strcasecmp(unit,"seconds") || !strcasecmp(unit,"second")) scale=1;
    else if (!strcasecmp(unit,"m") || !strcasecmp(unit,"minutes") || !strcasecmp(unit,"minute")) scale=60;
    else if (!strcasecmp(unit,"h") || !strcasecmp(unit,"hours") || !strcasecmp(unit,"hour")) scale=3600;
    else if (!strcasecmp(unit,"d") || !strcasecmp(unit,"days") || !strcasecmp(unit,"day")) scale=86400;
    else if (!strcasecmp(unit,"w") || !strcasecmp(unit,"weeks") || !strcasecmp(unit,"week")) scale=604800;
    return count*scale;
}

static int named_weekday(const char *text,size_t length)
{
    static const char *const days[]={"Sunday","Monday","Tuesday","Wednesday","Thursday","Friday","Saturday"};
    for (int i=0;i<7;i++)
        if ((length==3 || length==strlen(days[i])) && !strncasecmp(text,days[i],length)) return i;
    return -1;
}

static bool date_clock(const char *clock,Id *seconds)
{
    clock=skip_space(clock);
    if (word(clock,"at")) clock=skip_space(clock+2);
    if (!*clock || !strcasecmp(clock,"morning")) *seconds=9*3600;
    else if (!strcasecmp(clock,"noon")) *seconds=12*3600;
    else return reminder_clock(clock,seconds);
    return true;
}

static Id reminder_date(const char *text,Id now,const char *zone)
{
    if (word(text,"on")) text=skip_space(text+2);
    Id seconds, midnight=day_start(local_time(zone,now));
    if (word(text,"tomorrow") || word(text,"today")) {
        bool tomorrow=word(text,"tomorrow");
        return date_clock(text+(tomorrow ? 8 : 5),&seconds)
            ? utc_time(zone,midnight+(tomorrow ? 86400LL : 0)+seconds) : 0;
    }
    bool next=word(text,"next");
    const char *day=next ? skip_space(text+4) : text;
    size_t length=strcspn(day," \t");
    int weekday=named_weekday(day,length);
    if (weekday>=0 && date_clock(day+length,&seconds)) {
        Id due=midnight+((weekday-week_day(midnight)+7)%7)*86400LL+seconds;
        if (due<midnight+86400 && next) due+=7*86400LL;
        if (utc_time(zone,due)<=now) due+=7*86400LL;
        return utc_time(zone,due);
    }
    if (strlen(text)<10 || text[4]!='-' || text[7]!='-' || (text[10] && text[10]!='T' && text[10]!=' ')) return 0;
    struct tm date={0};
    const char *end=strptime(text,"%Y-%m-%d",&date);
    if (end!=text+10 || !date_clock(*end=='T' ? end+1 : end,&seconds)) return 0;
    int year=date.tm_year, month=date.tm_mon, date_day=date.tm_mday;
    Id day_time=timegm(&date);
    if (date.tm_year!=year || date.tm_mon!=month || date.tm_mday!=date_day) return 0;
    return utc_time(zone,day_time+seconds);
}

static char *last_phrase(char *text,const char *phrase)
{
    char *last=NULL;
    for (char *p=text;(p=strcasestr(p,phrase))!=NULL;p++) last=p;
    return last;
}

static Id reminder_repeat(char *text,Id now,const char *zone,const char **repeat,Id *wall_seconds)
{
    char *at=last_phrase(text," at ");
    Id seconds=9*3600;
    if (at) {
        if (!date_clock(at+4,&seconds)) return 0;
        *at=0;
    }
    trim_end(text);
    Id day=day_start(local_time(zone,now));
    if (!strcasecmp(text,"day") || !strcasecmp(text,"daily")) {
        *repeat="daily";
        if (utc_time(zone,day+seconds)<=now) day+=86400;
    } else if (!strcasecmp(text,"weekday") || !strcasecmp(text,"weekdays") || !strcasecmp(text,"working day") ||
               !strcasecmp(text,"working days") || !strcasecmp(text,"workday") || !strcasecmp(text,"workdays") ||
               !strcasecmp(text,"mon-fri") || !strcasecmp(text,"Monday to Friday")) {
        *repeat="weekdays";
        if (utc_time(zone,day+seconds)<=now) day+=86400;
        while (!work_day(day)) day+=86400;
    } else {
        int target=week_day(day);
        if (strcasecmp(text,"week") && strcasecmp(text,"weekly")) {
            target=named_weekday(text,strlen(text));
            if (target<0) return 0;
        }
        *repeat="weekly";
        day+=((target-week_day(day)+7)%7)*86400LL;
        if (utc_time(zone,day+seconds)<=now) day+=7*86400;
    }
    *wall_seconds=seconds;
    return utc_time(zone,day+seconds);
}

static Id reminder_due(char *text,Id now,const char *zone,const char **repeat,Id *wall_seconds)
{
    /* Try the repeat phrase first because its time contains "at". */
    char *split=last_phrase(text," every ");
    if (split) {
        char *tail=strdup(skip_space(split+7));
        Id due=tail ? reminder_repeat(tail,now,zone,repeat,wall_seconds) : 0;
        free(tail);
        if (due) { *split=0; return due; }
    }
    split=last_phrase(text," in ");
    if (split) {
        Id delay=reminder_delay(skip_space(split+4));
        if (delay) { *split=0; return now+delay; }
    }
    char *at=last_phrase(text," at ");
    for (char *p=text; *p; p++) {
        if (*p!=' ' || p==text) continue;
        const char *tail=skip_space(p+1);
        Id due=reminder_date(tail,now,zone);
        if (!due) continue;
        *p=0;
        if (at && at+3==p) *at=0;
        else if (at && at+4<p) {
            Id seconds;
            if (date_clock(at+4,&seconds)) {
                due=utc_time(zone,day_start(local_time(zone,due))+seconds);
                *at=0;
            }
        }
        return due;
    }
    split=last_phrase(text," at ");
    if (split) {
        Id date=reminder_date(skip_space(split+4),now,zone);
        if (date) { *split=0; return date; }
        char *clock=strdup(skip_space(split+4));
        if (!clock) return 0;
        char *tomorrow=last_phrase(clock," tomorrow"), *today=last_phrase(clock," today");
        if (tomorrow && tomorrow[9]) tomorrow=NULL;
        if (today && today[6]) today=NULL;
        if (tomorrow || today) *(tomorrow ? tomorrow : today)=0;
        Id seconds=0, due=0;
        if (reminder_clock(clock,&seconds)) {
            Id day=day_start(local_time(zone,now))+(tomorrow ? 86400LL : 0);
            due=utc_time(zone,day+seconds);
            if (due<=now && !today) due=utc_time(zone,day+86400+seconds);
            *split=0;
        }
        free(clock);
        return due;
    }
    return 0;
}

static bare_response *automation_reply(Context *c,const char *text)
{
    Json *out=json_object_new_object();
    add(out,"handled",json_object_new_boolean(true));
    add_text(out,"text",text);
    context_close(c);
    return reply(c->req,out,200);
}

static bare_response *automation_problem(Context *c,int status,const char *text)
{
    context_close(c);
    return problem(c->req,status,text);
}

static void preview_entry(char *out,size_t size,const char *text)
{
    snprintf(out,size,"%s",text);
    size_t length=strlen(out);
    if (text[length]) {
        while (length && ((unsigned char)text[length]&0xc0)==0x80) length--;
        out[length]=0;
    }
    clean_space(out);
}

static bare_response *automation_list(Context *c,const char *app)
{
    Json *list=automation_entries(c,app,true);
    if (!list) return automation_problem(c,503,"Unable to list channel apps.");
    Buffer text={0};
    bool feed=app_is_feed(app);
    char zone[97];
    if (!feed) actor_zone(c,zone,time(NULL));
    size_t count=json_object_array_length(list);
    for (size_t n=0;n<count;n++) {
        Json *entry=json_object_array_get_idx(list,n);
        char preview[121];
        if (feed) {
            const char *title=str(entry,"title");
            preview_entry(preview,sizeof(preview),*title ? title : str(entry,"url"));
            const char *status=str(entry,"status");
            buf(&text,"%s%lld. %s%s",text.len ? "\n" : "",val(entry,"id"),preview,
                !strcmp(status,"error") ? " (check failed)" : !strcmp(status,"pending") ? " (waiting for first check)" : "");
        } else {
            preview_entry(preview,sizeof(preview),str(entry,"body"));
            time_t local=(time_t)local_time(zone,val(entry,"due"));
            struct tm calendar;
            char date[24]="";
            if (gmtime_r(&local,&calendar)) strftime(date,sizeof(date),"%Y-%m-%d %H:%M",&calendar);
            const char *repeat=str(entry,"repeat");
            buf(&text,"%s%lld. %s%s · %s %s%s%s",text.len ? "\n" : "",val(entry,"id"),
                flag(entry,"personal") ? "Personal: " : "",preview,date,zone,
                *repeat ? " · " : "",repeat);
        }
    }
    json_object_put(list);
    bare_response *response=text.failed ? automation_problem(c,503,"Unable to list channel apps.") :
        automation_reply(c,text.data ? text.data : feed ? "This channel has no feed subscriptions." :
            "You and this channel have no upcoming reminders.");
    clear(&text);
    return response;
}

static const char *reminder_target(const Context *c,const char *text,bool *personal)
{
    size_t target=strcspn(text," \t\r\n");
    if (*text=='#') {
        sqlite3_stmt *s=sql(c->db,"SELECT name FROM channels WHERE id=?","i",c->channel);
        bool here=s && sqlite3_step(s)==SQLITE_ROW && strlen(col(s,0))==target-1 &&
            !strncasecmp(text+1,col(s,0),target-1);
        sqlite3_finalize(s);
        if (!here) return NULL;
    } else if (word(text,"me")) *personal=true;
    else if (*text=='@') return NULL;
    else if (!word(text,"here")) return text;
    const char *body=skip_space(text+target);
    if (word(body,"to")) return skip_space(body+2);
    if (*personal && word(body,"about")) return skip_space(body+5);
    return body;
}

static AutomationResult reminder_from_command(const Context *c,const char *command)
{
    bool personal=false;
    const char *body=reminder_target(c,command,&personal);
    if (!body) return (AutomationResult){422,"Use /remind me for a personal reminder or /remind here for this channel."};
    char *text=strdup(body);
    if (!text) return (AutomationResult){503,"Unable to set the reminder."};
    char zone[97];
    Id now=time(NULL);
    actor_zone(c,zone,now);
    const char *repeat="";
    Id wall_seconds=-1, due=reminder_due(text,now,zone,&repeat,&wall_seconds);
    trim_end(text);
    size_t length=strlen(text);
    char *message=text;
    if (length>=2 && (*text=='"' || *text=='\'') && text[length-1]==*text) {
        text[length-1]=0;
        message++;
    } else if (length>=6 && !strncmp(text,"“",3) && !strcmp(text+length-3,"”")) {
        text[length-3]=0;
        message+=3;
    }
    AutomationResult result=due ? add_reminder(c,message,due,repeat,wall_seconds,personal) : (AutomationResult){422,reminder_help};
    free(text);
    return result;
}

bare_response *official_automation_command(Context *c,const char *command,const char *arguments)
{
    const char *app=!strcmp(command,"/feed") ? rss_app : !strcmp(command,"/remind") ? reminder_app : NULL;
    if (!app) return NULL;
    if (!automation_live(c->db,c->workspace,c->channel,app))
        return app_is_feed(app) ? NULL : automation_reply(c,"Reminders are disabled here. Open this channel’s Apps page to check its settings.");
    bool feed=app_is_feed(app);
    char *input=strdup(arguments);
    if (!input) return automation_problem(c,503,"Command temporarily unavailable.");
    trim_end(input);
    const char *help=feed ? feed_help : reminder_help;
    bare_response *response=NULL;
    if (!*input || !strcasecmp(input,"help")) response=automation_reply(c,help);
    else if (!strcasecmp(input,"list")) response=automation_list(c,app);
    else if (!context_write(c) || !automation_live(c->db,c->workspace,c->channel,app) ||
        !channel_joined(c->db,c->channel,c->actor->id) || !channel_post_allowed(c->db,c->channel,c->actor->id))
        response=automation_problem(c,403,"You do not have permission to use this app in this channel.");
    else {
        AutomationResult result={422,help};
        if (word(input,"remove") || word(input,"cancel") || word(input,"delete"))
            result=remove_automation(c,app,integer(skip_space(input+6)),true);
        else if (feed && word(input,"subscribe")) result=add_feed(c,skip_space(input+9));
        else if (!feed) result=reminder_from_command(c,input);
        if (result.status==200 && !request_commit(c->req))
            result=(AutomationResult){503,"Unable to save the changes."};
        response=result.status==200 ? automation_reply(c,result.text) : automation_problem(c,result.status,result.text);
    }
    free(input);
    return response;
}
