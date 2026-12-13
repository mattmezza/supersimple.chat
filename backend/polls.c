#include "chat.h"
#include <string.h>

static const char *const poll_emojis[] = {"1️⃣", "2️⃣", "3️⃣", "4️⃣", "5️⃣", "6️⃣", "7️⃣", "8️⃣"};
static const char *const poll_hint = "\"Question\" \"First choice\" \"Second choice\"";

static bool polls_enabled(const Context *c)
{
    return official_app_enabled(c->db,c->workspace,c->channel,"polls");
}

void poll_command_option(const Context *c, const char *prefix, Json *options)
{
    if (strncmp("/poll",prefix,strlen(prefix)) || !polls_enabled(c) || json_object_array_length(options)>=12) return;
    for (size_t index=0;index<json_object_array_length(options);index++)
        if (!strcmp(str(json_object_array_get_idx(options,index),"command"),"/poll")) return;
    Json *option=json_object_new_object();
    if (!option) return;
    add_text(option,"command","/poll");
    add_text(option,"name","Polls");
    add_text(option,"hint",poll_hint);
    json_object_array_add(options,option);
}

static size_t poll_fields(bare_request *r, const char *args, const char **fields, size_t capacity)
{
    size_t count=0;
    while (*args) {
        args+=strspn(args," \t");
        if (!*args) break;
        if (*args++!='"' || count>=capacity) return 0;
        const char *end=args+strcspn(args,"\"\r\n");
        const char *start=args+strspn(args," \t");
        args=end+(*end=='"');
        if (*end!='"' || start>=end || (*args && *args!=' ' && *args!='\t')) return 0;
        while (end[-1]==' ' || end[-1]=='\t') end--;
        size_t length=(size_t)(end-start);
        if (length>(count ? 200U : 300U)) return 0;
        fields[count]=request_string(r,(bare_str){start,length});
        for (size_t index=1;index<count;index++)
            if (!strcmp(fields[index],fields[count])) return 0;
        count++;
    }
    return count;
}

bare_response *poll_command(Context *c, const char *command, const char *args)
{
    if (strcmp(command,"/poll") || !polls_enabled(c)) return NULL;
    bare_request *r=c->req;
    const char *fields[1+sizeof(poll_emojis)/sizeof(*poll_emojis)];
    size_t count=poll_fields(r,args,fields,sizeof(fields)/sizeof(*fields));
    if (count<3) {
        context_close(c);
        Json *out=json_object_new_object();
        add(out,"handled",json_object_new_boolean(true));
        add_text(out,"text","Use /poll \"Question\" \"First choice\" \"Second choice\". Add two to eight distinct choices in quotes.");
        return reply(r,out,200);
    }
    Buffer body={0};
    buf(&body,"%s\n\n",fields[0]);
    for (size_t index=1;index<count;index++)
        buf(&body,"%s %s\n",poll_emojis[index-1],fields[index]);
    buf(&body,"\nReact to vote for one or more choices.");

    bool ready=!body.failed && context_write(c) && polls_enabled(c) &&
        channel_joined(c->db,c->channel,c->actor->id) && channel_post_allowed(c->db,c->channel,c->actor->id) &&
        number(c->db,"SELECT 1 FROM channels WHERE id=? AND archived IS NULL","i",c->channel);
    Id id=ready ? insert_message(c,body.data,0,0,"") : 0;
    clear(&body);
    bool saved=id>0;
    for (size_t index=1;saved && index<count;index++)
        saved=run_sql(c->db,"INSERT INTO poll_options(message_id,position,emoji) VALUES(?,?,?)",
            "iis",id,(Id)index,poll_emojis[index-1]);
    bool committed=saved && request_commit(r);
    context_close(c);
    if (!committed) return problem(r,ready ? 503 : 403,ready ? "Could not post the poll." : "This poll command is unavailable in this channel.");
    Json *out=json_object_new_object();
    add(out,"handled",json_object_new_boolean(true));
    return reply(r,out,200);
}
