#include "chat.h"
#include "bare_http_client.h"
#include "bare_middleware.h"

#include <openssl/crypto.h>
#include <openssl/hmac.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

enum { QUERY_LIMIT=640, URL_LIMIT=2048, ITEM_COUNT=18, PAGE_LIMIT=100, SELECTION_SECONDS=1800 };

static pthread_once_t configuration=PTHREAD_ONCE_INIT;
static char api_key[257];
static bare_rate_limiter *search_rate;
static atomic_int open_requests;

static bool valid_key(const char *key)
{
    return *key && strspn(key,"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")==strlen(key);
}

static void read_key(const char *path, char key[257])
{
    FILE *file=path && *path ? fopen(path,"rb") : NULL;
    if (!file) return;
    char line[260]={0};
    size_t size=fread(line,1,sizeof(line)-1,file);
    bool complete=feof(file) && !ferror(file) && !memchr(line,0,size);
    fclose(file);
    while (size && (line[size-1]=='\n' || line[size-1]=='\r')) line[--size]=0;
    if (complete && size<257 && valid_key(line)) memcpy(key,line,size+1);
    OPENSSL_cleanse(line,sizeof(line));
}

static void configure(void)
{
    const char *value=getenv("SSC_KLIPY_API_KEY");
    if (!value || !*value) value=getenv("CHAT_KLIPY_API_KEY");
    if (value && *value) {
        if (strlen(value)<sizeof(api_key) && valid_key(value)) memcpy(api_key,value,strlen(value)+1);
    } else {
        const char *path=getenv("SSC_KLIPY_API_KEY_FILE");
        if (!path || !*path) path=getenv("CHAT_KLIPY_API_KEY_FILE");
        read_key(path,api_key);
    }
    bare_rate_open(&(bare_rate_options){.requests=45,.window_ms=60000,.capacity=4096},&search_rate);
}

bool klipy_available(void)
{
    pthread_once(&configuration,configure);
    return *api_key && search_rate;
}

static bool opaque_id(Buffer *data, char out[65])
{
    unsigned char digest[32];
    unsigned length=0;
    if (data->failed || !HMAC(EVP_sha256(),api_key,(int)strlen(api_key),(const unsigned char *)data->data,
                             data->len,digest,&length) || length!=sizeof(digest)) return false;
    for (size_t i=0;i<sizeof(digest);i++) snprintf(out+2*i,3,"%02x",digest[i]);
    return true;
}

static bool customer_id(const Context *c, char out[65])
{
    const app_state *app=bare_request_app_context(c->req);
    sqlite3_stmt *user=sql(c->db,"SELECT profile_key FROM users WHERE id=?","i",c->actor->id);
    Buffer payload={0};
    bool found=user && sqlite3_step(user)==SQLITE_ROW;
    if (found) buf(&payload,"customer\n%s\n%s\n%lld",app->origin ? app->origin : "",col(user,0),c->actor->id);
    sqlite3_finalize(user);
    bool ready=found && opaque_id(&payload,out);
    clear(&payload);
    return ready;
}

static bool media_url(const char *url)
{
    static const char *const allowed[]={"https://static.klipy.com/","https://static1.klipy.com/","https://static2.klipy.com/"};
    size_t len=strlen(url);
    if (!len || len>URL_LIMIT || strpbrk(url,"\\<>\"`")) return false;
    for (const unsigned char *p=(const unsigned char *)url;*p;p++)
        if (*p<=32 || *p>=127) return false;
    for (size_t i=0;i<sizeof(allowed)/sizeof(*allowed);i++)
        if (!strncmp(url,allowed[i],strlen(allowed[i])) && len>strlen(allowed[i])) return true;
    return false;
}

static bool slug_valid(const char *slug)
{
    size_t length=strlen(slug);
    return length && length<=180 && strspn(slug,"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")==length;
}

static Json *gif_reference(const char *slug, const char *url, const char *title, const char *credit, Id width, Id height)
{
    if (!slug_valid(slug) || !media_url(url) || strlen(title)>512 || strlen(credit)>512 ||
        width<1 || width>8192 || height<1 || height>8192) return NULL;
    Json *gif=json_object_new_object();
    add_text(gif,"slug",slug);
    add_text(gif,"url",url);
    add_text(gif,"title",title);
    add_text(gif,"credit",credit);
    add_int(gif,"width",width);
    add_int(gif,"height",height);
    return gif;
}

static bool selection_signature(const Context *c, Json *gif, Id expires, const char *term, char out[65])
{
    Buffer payload={0};
    buf(&payload,"selection\n%lld/%lld/%lld/%lld\n%zu:%s%s",c->workspace,c->channel,c->actor->id,expires,
        strlen(term),term,json_object_to_json_string_ext(gif,JSON_C_TO_STRING_PLAIN));
    bool ready=opaque_id(&payload,out);
    clear(&payload);
    return ready;
}

static int provider_request(bare_request *r, const char *target, Json *body, Json **response)
{
    enum { response_limit=256*1024 };
    const app_state *app=bare_request_app_context(r);
    bare_http_client client=app->klipy_http;
    bare_http_options opts={.origin="https://api.klipy.com",.timeout_ms=3500,.max_response=response_limit};
    if (!client.send && bare_curl_http(&opts,&client)!=BARE_OK) return 0;
    static const bare_header headers[]={{"Accept","application/json"},{"Content-Type","application/json"}};
    const char *data=body ? json_object_to_json_string_ext(body,JSON_C_TO_STRING_PLAIN) : "";
    bare_http_call call={.method=body ? BARE_POST : BARE_GET,.target=target,.headers=headers,
        .header_count=body ? 2 : 1,.body={data,strlen(data)}};
    char *bytes=malloc(response_limit);
    if (!bytes) return 0;
    bare_http_result result;
    bool sent=bare_http_send(&client,r,&call,(bare_http_buffers){.body=bytes,.body_capacity=response_limit},&result)==BARE_OK;
    if (sent && result.status==200 && response) *response=read_json(result.body);
    free(bytes);
    return sent ? result.status : 0;
}

static bool gif_scope(const Context *c)
{
    return c->channel && channel_joined(c->db,c->channel,c->actor->id) &&
        channel_post_allowed(c->db,c->channel,c->actor->id) &&
        !number(c->db,"SELECT archived FROM channels WHERE id=?","i",c->channel) &&
        official_app_enabled(c->db,c->workspace,c->channel,"gifs");
}

void klipy_command_option(const Context *c, const char *prefix, Json *options)
{
    size_t count=json_object_array_length(options);
    if (count>=12 || strncmp("/gif",prefix,strlen(prefix)) || !klipy_available() || !gif_scope(c)) return;
    for (size_t i=0;i<count;i++)
        if (!strcmp(str(json_object_array_get_idx(options,i),"command"),"/gif")) return;
    Json *option=json_object_new_object();
    add_text(option,"command","/gif");
    add_text(option,"name","GIFs");
    add_text(option,"hint","search Klipy for a GIF");
    json_object_array_add(options,option);
}

bare_response *klipy_command(Context *c, const char *command, const char *arguments)
{
    if (strcmp(command,"/gif")) return NULL;
    Json *out=json_object_new_object();
    add(out,"handled",json_object_new_boolean(true));
    if (!klipy_available()) add_text(out,"text","GIFs require Klipy setup on this server.");
    else if (!gif_scope(c)) add_text(out,"text","Open Apps to enable GIFs in this channel or workspace.");
    else if (strlen(arguments)>QUERY_LIMIT || strpbrk(arguments,"\r\n\t"))
        add_text(out,"text","Enter a short search after /gif.");
    else add_text(out,"gif_query",arguments);
    context_close(c);
    return reply(c->req,out,200);
}

static Json *rendition(Json *file, const char *const sizes[], size_t count, const char *format)
{
    for (size_t i=0;i<count;i++) {
        Json *candidate=item(item(file,sizes[i]),format);
        if (media_url(str(candidate,"url")) && val(candidate,"width")>0 && val(candidate,"height")>0)
            return candidate;
    }
    return NULL;
}

static const char *source_credit(Json *result)
{
    const char *credit=str(result,"username");
    if (!*credit) credit=str(item(result,"user"),"username");
    if (!*credit) credit=str(result,"source");
    return credit;
}

static bool append_result(Json *items, Json *result, const Context *c, const char *term, Id expires)
{
    if (strcmp(str(result,"type"),"gif")) return false;
    static const char *const sizes[]={"md","hd","sm","xs"}, *const previews[]={"sm","xs","md","hd"};
    Json *file=item(result,"file");
    Json *full=rendition(file,sizes,4,"gif");
    Json *small=rendition(file,previews,4,"gif");
    Json *still=rendition(file,previews,4,"jpg");
    Json *gif=gif_reference(str(result,"slug"),str(full,"url"),str(result,"title"),source_credit(result),
                            val(full,"width"),val(full,"height"));
    char signature[65];
    if (!gif || !selection_signature(c,gif,expires,term,signature)) {
        json_object_put(gif);
        return false;
    }
    Json *choice=json_object_new_object();
    add(choice,"gif",gif);
    add_text(choice,"preview",str(small,"url"));
    add_text(choice,"still",str(still,"url"));
    add_int(choice,"expires",expires);
    add_text(choice,"signature",signature);
    json_object_array_add(items,choice);
    return true;
}

bare_response *klipy_gifs(bare_request *r)
{
    Context c;
    if (!context_open(&c,r,false)) return problem(r,404,"Conversation unavailable.");
    if (!klipy_available() || !gif_scope(&c)) {
        context_close(&c);
        return problem(r,404,"GIFs are unavailable in this conversation.");
    }
    const char *term=query(r,"q"), *page_text=query(r,"page");
    Id page=*page_text ? integer(page_text) : 1;
    if (strlen(term)>QUERY_LIMIT || strpbrk(term,"\r\n\t") || page<1 || page>PAGE_LIMIT) {
        context_close(&c);
        return problem(r,422,"Check your GIF search and try again.");
    }
    char customer[65];
    bool ready=customer_id(&c,customer);
    context_close(&c);
    if (!ready) return problem(r,503,"GIFs are temporarily unavailable.");
    unsigned retry=0;
    if (bare_rate_take(search_rate,r,(bare_str){customer,64},&retry)!=BARE_OK || retry)
        return problem(r,429,"Too many GIF searches. Try again in a minute.");
    if (atomic_fetch_add(&open_requests,1)>=4) {
        atomic_fetch_sub(&open_requests,1);
        return problem(r,503,"GIF search is busy. Try again in a moment.");
    }
    char *escaped=curl_easy_escape(NULL,term,0);
    char target[3*QUERY_LIMIT+400];
    snprintf(target,sizeof(target),"/api/v1/%s/gifs/%s?page=%lld&per_page=%d&customer_id=%s"
        "&content_filter=high&format_filter=gif,jpg&q=%s",api_key,*term ? "search" : "trending",page,ITEM_COUNT,
        customer,escaped ? escaped : "");
    Json *remote=NULL;
    int status=escaped ? provider_request(r,target,NULL,&remote) : 0;
    curl_free(escaped);
    atomic_fetch_sub(&open_requests,1);
    if (status==429) return problem(r,429,"GIF search is busy. Try again in a moment.");
    Json *data=item(remote,"data"), *results=item(data,"data");
    if (!flag(remote,"result") || !json_object_is_type(results,json_type_array) ||
        json_object_array_length(results)>ITEM_COUNT) {
        json_object_put(remote);
        return problem(r,503,"GIFs are temporarily unavailable.");
    }
    Json *out=json_object_new_object(), *items=json_object_new_array();
    add(out,"items",items);
    add_int(out,"next",page<PAGE_LIMIT && flag(data,"has_next") ? page+1 : 0);
    Id expires=time(NULL)+SELECTION_SECONDS;
    /* An unsupported item, including an advert, makes the whole response unavailable. */
    for (size_t i=0;i<json_object_array_length(results);i++) {
        if (!append_result(items,json_object_array_get_idx(results,i),&c,term,expires)) {
            json_object_put(remote);
            json_object_put(out);
            return problem(r,503,"GIF results are unavailable. Try again in a moment.");
        }
    }
    json_object_put(remote);
    return reply(r,out,200);
}

static void register_share(bare_request *r, const char *slug, const char *customer, const char *term)
{
    if (atomic_fetch_add(&open_requests,1)<4) {
        char target[480];
        snprintf(target,sizeof(target),"/api/v1/%s/gifs/share/%s",api_key,slug);
        Json *body=json_object_new_object();
        add_text(body,"customer_id",customer);
        add_text(body,"q",term);
        provider_request(r,target,body,NULL);
        json_object_put(body);
    }
    atomic_fetch_sub(&open_requests,1);
}

bare_response *klipy_send(bare_request *r)
{
    bare_str raw=bare_request_body(r);
    Json *input=raw.len<=8192 ? read_json(raw) : NULL, *choice=item(input,"gif");
    Json *gif=gif_reference(str(choice,"slug"),str(choice,"url"),str(choice,"title"),str(choice,"credit"),
                           val(choice,"width"),val(choice,"height"));
    const char *nonce=str(input,"nonce"), *term=str(input,"q"), *signature=str(input,"signature");
    Id expires=val(input,"expires"), quote=val(input,"quote"), thread=val(input,"thread");
    if (!gif || strlen(term)>QUERY_LIMIT || strlen(signature)!=64 || !*nonce || strlen(nonce)>80 ||
        strspn(nonce,"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")!=strlen(nonce) ||
        quote<0 || thread<0) {
        json_object_put(input);
        json_object_put(gif);
        return problem(r,422,"Choose a GIF from the picker.");
    }
    Context c;
    if (!context_open(&c,r,false)) {
        json_object_put(input);
        json_object_put(gif);
        return problem(r,404,"Conversation unavailable.");
    }
    unsigned status=404;
    const char *error="GIFs are unavailable in this conversation.";
    char expected[65], customer[65];
    Id id=0;
    bool replay=false;
    if (klipy_available() && gif_scope(&c) && context_write(&c) && gif_scope(&c)) {
        replay=number(c.db,"SELECT 1 FROM messages WHERE channel_id=? AND user_id=? AND nonce=?","iis",
                      c.channel,c.actor->id,nonce)>0;
        if ((!replay && expires<time(NULL)) || !selection_signature(&c,gif,expires,term,expected) ||
            CRYPTO_memcmp(expected,signature,64)) {
            status=422;
            error="This GIF selection has expired. Search again to send it.";
        } else if (thread_locked(c.db,c.channel,thread)) {
            status=409;
            error="This thread is locked.";
        } else {
            id=insert_klipy_message(&c,gif,quote,thread,nonce);
            bool ready=id && context_commit(&c);
            bool shared=ready && !replay && customer_id(&c,customer);
            context_close(&c);
            if (shared) register_share(r,str(gif,"slug"),customer,term);
            if (!ready) id=0;
            status=422;
            error="Couldn’t send this GIF.";
        }
    }
    if (c.db) context_close(&c);
    json_object_put(input);
    json_object_put(gif);
    if (!id) return problem(r,status,error);
    Json *out=json_object_new_object();
    add_int(out,"id",id);
    return reply(r,out,201);
}
