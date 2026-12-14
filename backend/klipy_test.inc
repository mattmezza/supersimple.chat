typedef struct {
    unsigned searches, shares;
    char customer[65];
    bool rotated;
} KlipyFixture;

static bare_status klipy_fixture(void *context, const bare_request *r, const bare_http_call *call,
                                 bare_http_buffers buffers, bare_http_result *result)
{
    (void)r;
    KlipyFixture *fixture=context;
    const char *response="{\"result\":true}";
    if (call->method==BARE_GET) {
        assert(!strncmp(call->target,"/api/v1/fixture-key/gifs/",25));
        assert(strstr(call->target,"content_filter=high&format_filter=gif,jpg"));
        const char *customer=strstr(call->target,"customer_id=");
        assert(customer);
        customer+=strlen("customer_id=");
        assert(strspn(customer,"0123456789abcdef")==64);
        if (!fixture->searches) memcpy(fixture->customer,customer,64);
        else assert(!strncmp(fixture->customer,customer,64));
        if (strstr(call->target,"/search?")) assert(strstr(call->target,"q=nice%20work"));
        else assert(strstr(call->target,"/trending?"));
        fixture->searches++;
        response="{\"result\":true,\"data\":{\"has_next\":true,\"data\":["
            "{\"slug\":\"approved-slug\",\"type\":\"gif\",\"title\":\"Nice work\",\"username\":\"creator\","
            "\"file\":{\"md\":{\"gif\":{\"url\":\"https://static1.klipy.com/gif.gif?a=1&b=2\",\"width\":240,\"height\":180}},"
            "\"sm\":{\"gif\":{\"url\":\"https://static.klipy.com/small.gif\",\"width\":120,\"height\":90},"
            "\"jpg\":{\"url\":\"https://static.klipy.com/still.jpg\",\"width\":120,\"height\":90}}}}]}}";
    } else {
        assert(call->method==BARE_POST && fixture->rotated &&
               !strcmp(call->target,"/api/v1/rotated-fixture-key/gifs/share/approved-slug"));
        Json *body=read_json(call->body);
        assert(body && !strcmp(str(body,"customer_id"),fixture->customer) && !strcmp(str(body,"q"),"nice work"));
        json_object_put(body);
        fixture->shares++;
    }
    size_t length=strlen(response);
    assert(length<=buffers.body_capacity);
    memcpy(buffers.body,response,length);
    *result=(bare_http_result){.status=200,.body={buffers.body,length}};
    return BARE_OK;
}

static void klipy_flows(app_state *state)
{
    KlipyFixture fixture={0};
    state->klipy_http=(bare_http_client){.context=&fixture,.send=klipy_fixture};
    const bare_app app=app_routes(state);
    sqlite3 *db=chat_db(state);
    assert(db);
    bare_session_ticket ticket, second;
    assert(bare_session_prepare(&ticket)==BARE_OK && bare_session_prepare(&second)==BARE_OK);
    assert(run_sql(db,"INSERT INTO sessions VALUES(?,1,?,unixepoch()+120)","ss",ticket.digest,ticket.csrf));
    assert(run_sql(db,"INSERT INTO sessions VALUES(?,2,?,unixepoch()+120)","ss",second.digest,second.csrf));
    char cookie[80], second_cookie[80];
    snprintf(cookie,sizeof(cookie),"chat=%s",ticket.token);
    snprintf(second_cookie,sizeof(second_cookie),"chat=%s",second.token);
    bare_header headers[]={{"Cookie",cookie},{"Host","localhost"},{"Origin","http://localhost"},
        {"X-CSRF-Token",ticket.csrf},{"Content-Type","application/json"},{"Accept","application/json"}};
    bare_test_input input={.method=BARE_GET,.target="/w/1/c/1/gifs",.headers=headers,.header_count=6};
    bare_test_response answer;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==404 && !fixture.searches);
    bare_test_response_destroy(&answer);
    const bare_str gif_command=BARE_STR("{\"text\":\"/gif nice work\"}");
    const bare_str install=BARE_STR("{\"action\":\"install\",\"app\":\"gifs\"}");
    const bare_str workspace_enable=BARE_STR("{\"action\":\"workspace-enable\",\"app\":\"gifs\"}");
    const bare_str workspace_disable=BARE_STR("{\"action\":\"workspace-disable\",\"app\":\"gifs\"}");
    const bare_str key=BARE_STR("{\"api_key\":\"fixture-key\"}");
    input.method=BARE_POST;
    input.target="/w/1/c/1/command";
    input.body=gif_command;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(contains(answer.body,"set up GIFs") && !fixture.searches);
    bare_test_response_destroy(&answer);
    input.target="/w/1/c/1/apps";
    input.body=install;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==503);
    bare_test_response_destroy(&answer);
    input.target="/w/1/apps";
    input.body=workspace_enable;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==503);
    bare_test_response_destroy(&answer);
    input.target="/w/1/apps/gifs/config";
    input.body=key;
    headers[0].value=second_cookie;
    headers[3].value=second.csrf;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==403);
    bare_test_response_destroy(&answer);
    input.method=BARE_GET;
    input.body=(bare_str){0};
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==403);
    bare_test_response_destroy(&answer);
    headers[0].value=cookie;
    headers[3].value=ticket.csrf;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(contains(answer.body,"\"configured\":false"));
    bare_test_response_destroy(&answer);
    input.method=BARE_POST;
    input.body=BARE_STR("{\"api_key\":\"bad/key\"}");
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==422);
    bare_test_response_destroy(&answer);
    input.body=key;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(contains(answer.body,"\"configured\":true") && !contains(answer.body,"fixture-key") && !fixture.searches);
    bare_test_response_destroy(&answer);
    assert(!official_app_installed(db,1,"gifs"));
    assert(!klipy_available(db,2));
    input.target="/w/1/c/1/apps";
    input.body=install;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    bare_test_response_destroy(&answer);
    assert(!official_app_enabled(db,1,6,"gifs"));

    input.target="/w/1/apps";
    input.body=workspace_enable;
    headers[0].value=second_cookie;
    headers[3].value=second.csrf;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==403);
    bare_test_response_destroy(&answer);
    headers[0].value=cookie;
    headers[3].value=ticket.csrf;
    Id dm_revision=number(db,"SELECT revision FROM channels WHERE id=6","");
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    bare_test_response_destroy(&answer);
    assert(number(db,"SELECT revision FROM channels WHERE id=6","")>dm_revision);
    assert(official_app_enabled(db,1,4,"gifs"));
    assert(!official_app_enabled(db,2,6,"gifs"));
    input.target="/w/1/direct-messages/send";
    input.body=BARE_STR("{\"users\":[2,3],\"body\":\"GIF workspace scope\",\"nonce\":\"gif-group-fixture\"}");
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    Json *group=read_json(answer.body);
    Id group_id=val(group,"id");
    json_object_put(group);
    bare_test_response_destroy(&answer);
    assert(group_id>0 && official_app_enabled(db,1,group_id,"gifs"));
    headers[0].value=second_cookie;
    headers[3].value=second.csrf;
    input.target="/w/1/c/6/command";
    input.body=gif_command;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(contains(answer.body,"\"gif_query\":\"nice work\"") && !fixture.searches);
    bare_test_response_destroy(&answer);
    input.method=BARE_GET;
    input.body=(bare_str){0};
    input.target="/w/1/c/6/timeline?data=1";
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200 && contains(answer.body,"\"gifs\":1"));
    bare_test_response_destroy(&answer);
    input.target="/w/1/c/7/gifs";
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==404 && !fixture.searches);
    bare_test_response_destroy(&answer);
    headers[0].value=cookie;
    headers[3].value=ticket.csrf;
    input.method=BARE_POST;
    input.target="/w/1/apps";
    input.body=workspace_disable;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    bare_test_response_destroy(&answer);
    assert(!official_app_enabled(db,1,6,"gifs") && !official_app_enabled(db,1,4,"gifs"));
    assert(!official_app_enabled(db,1,group_id,"gifs"));
    assert(run_sql(db,"DELETE FROM channels WHERE id=?","i",group_id));

    input.target="/w/1/c/1/command";
    input.body=gif_command;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(contains(answer.body,"\"gif_query\":\"nice work\"") && !fixture.searches);
    bare_test_response_destroy(&answer);
    input.method=BARE_GET;
    input.target="/w/1/c/1/gifs";
    input.body=(bare_str){0};
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200 && fixture.searches==1);
    assert(!contains(answer.body,"fixture-key") && !contains(answer.body,fixture.customer));
    assert(contains(answer.body,"still.jpg") && !contains(answer.body,"\"poster\""));
    bare_test_response_destroy(&answer);
    input.target="/w/1/c/1/gifs?q=nice%20work&page=1&poster=1";
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200 && fixture.searches==2);
    Json *choices=read_json(answer.body);
    bare_test_response_destroy(&answer);
    assert(val(choices,"next")==2);
    Json *choice=json_object_array_get_idx(item(choices,"items"),0), *gif=item(choice,"gif");
    assert(!strcmp(str(gif,"credit"),"creator"));
    assert(!strcmp(str(gif,"poster"),"https://static.klipy.com/still.jpg"));
    add_text(choice,"q","nice work");
    add_text(choice,"nonce","test-gif-nonce");
    input.method=BARE_POST;
    input.target="/w/1/c/1/gifs";
    add_text(gif,"url","https://static.klipy.com/forged.gif");
    const char *body=json_object_to_json_string_ext(choice,JSON_C_TO_STRING_PLAIN);
    input.body=(bare_str){body,strlen(body)};
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==422 && !fixture.shares);
    bare_test_response_destroy(&answer);
    add_text(gif,"url","https://static1.klipy.com/gif.gif?a=1&b=2");
    body=json_object_to_json_string_ext(choice,JSON_C_TO_STRING_PLAIN);
    input.body=(bare_str){body,strlen(body)};
    headers[0].value=second_cookie;
    headers[3].value=second.csrf;
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==422 && !fixture.shares);
    bare_test_response_destroy(&answer);
    headers[0].value=cookie;
    headers[3].value=ticket.csrf;
    input.target="/w/1/apps/gifs/config";
    input.body=BARE_STR("{\"api_key\":\"rotated-fixture-key\"}");
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(!contains(answer.body,"rotated-fixture-key"));
    bare_test_response_destroy(&answer);
    fixture.rotated=true;
    input.target="/w/1/c/1/gifs";
    input.body=(bare_str){body,strlen(body)};
    for (int attempt=0;attempt<2;attempt++) {
        assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==201 && fixture.shares==1);
        bare_test_response_destroy(&answer);
    }
    json_object_put(choices);
    assert(number(db,"SELECT count(*) FROM messages WHERE nonce='test-gif-nonce' AND klipy_gif IS NOT NULL","")==1);
    assert(number(db,"SELECT count(*) FROM message_links ml JOIN messages m ON m.id=ml.message_id WHERE m.nonce='test-gif-nonce'","")==0);
    assert(run_sql(db,"DELETE FROM official_app_channels WHERE workspace_id=1 AND app_key='gifs' AND channel_id=1",""));
    input.method=BARE_GET;
    input.body=(bare_str){0};
    input.target="/w/1/c/1/timeline?data=1";
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(contains(answer.body,"\"gifs\":0") && contains(answer.body,"approved-slug"));
    bare_test_response_destroy(&answer);
    input.target="/w/1/c/1/timeline?read=0";
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    assert(contains(answer.body,"<figure class=\"klipy-message\"><div class=\"klipy-media\"") &&
           contains(answer.body,"<small class=\"klipy-attribution\">Powered by KLIPY</small></div><figcaption>creator</figcaption>") &&
           !contains(answer.body,"href=\"https://static1.klipy.com/"));
    bare_test_response_destroy(&answer);
    assert(run_sql(db,"DELETE FROM messages WHERE nonce='test-gif-nonce';", ""));
    input.method=BARE_POST;
    input.target="/w/1/apps";
    input.body=BARE_STR("{\"action\":\"uninstall\",\"app\":\"gifs\"}");
    assert(bare_test_request(&app,&input,&answer)==BARE_OK && answer.code==200);
    bare_test_response_destroy(&answer);
    assert(!klipy_available(db,1));
    assert(run_sql(db,"DELETE FROM sessions WHERE token IN (?,?)","ss",ticket.digest,second.digest));
    bare_session_clear(&ticket);
    bare_session_clear(&second);
    chat_close(db);
    state->klipy_http=(bare_http_client){0};
}
