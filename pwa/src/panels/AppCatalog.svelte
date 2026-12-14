<script>
  import ChannelApps from "./ChannelApps.svelte";
  import DataBox from "./DataBox.svelte";
  import Icon from "./Icon.svelte";

  let { data: initial, route, api, confirmAction, showWebhook, toast, showApps, showChannel, gifConfig,
    selectedApp = "", appLink, showWorkspaceSettings, workspaceSettingsLink,
    channel = 0, channels = [], embedded = false } = $props();
  let saved = $state(), busy = $state(false), gifSetupOpen = $state(false), destination = $state(0), gifError = $state("");
  let gifAccess = $state();
  let data = $derived(saved || initial);
  let appNames = $derived(Object.fromEntries(data.apps.map(app => [app.key, app.name])));

  async function change(action, fields = {}) {
    if (busy) return false;
    busy = true;
    try {
      const result = await api(route, { action, ...fields });
      if (result.token) showWebhook(result.token);
      saved = await api(route);
      if (action === "request") toast("App request sent.");
      return true;
    } catch (error) {
      toast(error.message);
      return false;
    } finally { busy = false; }
  }

  function uninstall(app) {
    confirmAction(`Uninstall ${app.name}?`, "This removes access across the workspace and stops any activity from the app.",
      "Uninstall app", async () => {
        if (await change("uninstall", { app: app.key }) && app.key === "gifs") gifAccess = undefined;
      });
  }

  function toggleGifSetup() {
    gifError = "";
    gifSetupOpen = !gifSetupOpen;
  }

  async function saveGifKey(event) {
    event.preventDefault();
    if (busy) return;
    const form = event.currentTarget;
    const key = new FormData(form).get("api_key").trim();
    if (!/^[A-Za-z0-9_-]{1,256}$/.test(key)) {
      gifError = "Enter a Klipy API key using letters, numbers, hyphens, or underscores.";
      return;
    }
    busy = true;
    gifError = "";
    try {
      const result = await api(gifConfig, { api_key: key });
      if (!result.configured) throw Error("The Klipy API key could not be saved.");
      form.reset();
      const apps = data.apps.map(app => app.key === "gifs"
        ? { ...app, available: true, enabled: app.granted || app.workspace_enabled } : app);
      saved = { ...data, apps };
      gifSetupOpen = false;
      toast("Klipy API key saved.");
    } catch (error) {
      gifError = error.message;
    } finally { busy = false; }
  }

  async function saveGifAccess(event, app) {
    event.preventDefault();
    const action = gifAccess === "all" ? "workspace-enable" : app.installed ? "workspace-disable" : "install";
    if (await change(action, { app: app.key })) {
      gifAccess = undefined;
      toast("GIF access saved.");
    }
  }
</script>

{#if channel}
  <ChannelApps {data} {route} {api} {channel} {selectedApp} {busy} {change} {confirmAction}
    {showChannel} {showApps} {appLink} {showWorkspaceSettings} {workspaceSettingsLink} />
{:else}
  {#if !embedded}
    <div class="page-head"><h1 tabindex="-1">Apps</h1></div>
  {/if}

  {#if data.admin}
    <DataBox title="App installation policy">
      <form class="form-stack app-policy" onsubmit={(event) => {
        event.preventDefault();
        void change("policy", { policy: new FormData(event.currentTarget).get("policy") });
      }}>
        <label>Who can install apps<select name="policy" value={data.policy}>
          <option value="approval">Admins approve app requests</option>
          <option value="members">Members can install apps</option>
        </select></label>
        <button type="submit" class="primary" disabled={busy}>Save policy</button>
      </form>
    </DataBox>
    {#if data.requests?.length}
      <DataBox title="App requests">
        <ul class="request-list">
          {#each data.requests as request (request.id)}
            <li>
              <div><strong>{appNames[request.app_key]}</strong><span>{request.requester} · {request.channel ? `#${request.channel}` : "Workspace"}</span></div>
              <div class="app-actions">
                <button type="button" class="secondary" disabled={busy} onclick={() => change("deny", { id: request.id })}>Decline</button>
                <button type="button" class="primary" disabled={busy} onclick={() => change("approve", { id: request.id })}>Approve</button>
              </div>
            </li>
          {/each}
        </ul>
      </DataBox>
    {/if}
  {/if}

  {#if channels.length}
    <form class="app-channel-switch" onsubmit={(event) => {
      event.preventDefault();
      if (destination) void showApps(destination);
    }}>
      <select aria-label="Channel apps" bind:value={destination}>
        <option value={0}>Choose a channel</option>
        {#each channels as room (room.id)}<option value={room.id}>#{room.name}</option>{/each}
      </select>
      <button type="submit" class="secondary" disabled={!destination}>Open channel apps</button>
    </form>
  {/if}

  {#if embedded}<h2 class="app-heading">App catalog</h2>{/if}
  <section class="app-grid" aria-label="App catalog">
    {#each data.apps as app (app.key)}
      {@const gifs = app.key === "gifs"}
      {@const currentAccess = app.workspace_enabled ? "all" : app.installed ? "channels" : ""}
      <article class="app-card" data-app={app.key}>
        <div class="app-card-header">
          <span class="app-icon"><Icon name={app.icon}/></span>
          <div>
            <svelte:element this={embedded ? "h3" : "h2"} class="app-name">{app.name}</svelte:element>
            <p>{app.description}</p>
          </div>
        </div>
        <div class="app-footer">
          <div class="app-status">
            {#if !app.available}
              {#if app.installed}<span>Installed</span>{/if}
              <span>Requires setup</span>
            {:else if app.key === "reminders"}<span><Icon name="check"/> Enabled by default</span>
            {:else if app.workspace_enabled}<span><Icon name="check"/> Enabled in all channels and DMs</span>
            {:else if app.installed}<span>Installed</span>
            {/if}
            {#if app.requested}<span><Icon name="clock"/> Pending approval</span>
            {:else if app.request_status === "denied"}<span>Request declined</span>
            {:else if app.request_status === "approved"}<span>Request approved</span>{/if}
          </div>
          <div class="app-actions">
            {#if gifs && data.admin}
              <button type="button" class={app.available ? "secondary" : "primary"} disabled={busy}
                aria-expanded={gifSetupOpen} onclick={toggleGifSetup}>
                {gifSetupOpen ? "Hide API key settings" : app.available ? "Manage API key" : "Set up"}
              </button>
            {/if}
            {#if app.key !== "reminders" && app.installed && data.admin}
              <button type="button" class="secondary" disabled={busy} onclick={() => uninstall(app)}>Uninstall</button>
            {:else if !app.installed && app.available}
              {#if !gifs && data.can_install}
                <button type="button" class="primary" disabled={busy} onclick={() => change("install", { app: app.key })}>Install</button>
              {:else if !data.admin && data.can_request && !app.requested}
                <button type="button" class="secondary" disabled={busy} onclick={() => change("request", { app: app.key })}>Request app</button>
              {/if}
            {/if}
          </div>
        </div>
        {#if gifs && gifSetupOpen && data.admin}
          <form class="form-stack app-usage gif-setup" onsubmit={saveGifKey}>
            <svelte:element this={embedded ? "h4" : "h3"}>GIF setup</svelte:element>
            <p>Open API Keys in the <a href="https://partner.klipy.com/" target="_blank" rel="noopener noreferrer">Klipy Partner Panel</a>
              and create a platform to get a test key.</p>
            <p>Klipy requires written approval for server-side requests. <a href="https://docs.klipy.com/" target="_blank" rel="noopener noreferrer">Klipy setup instructions</a></p>
            <label>{app.available ? "New Klipy API key" : "Klipy API key"}
              <input type="password" name="api_key" required maxlength="256" autocomplete="off" autocapitalize="none" spellcheck="false" disabled={busy} />
            </label>
            {#if gifError}<p class="form-error" role="alert">{gifError}</p>{/if}
            <button type="submit" class="primary" disabled={busy}>Save key</button>
          </form>
        {/if}
        {#if gifs && app.available && data.admin}
          <form class="form-stack app-usage gif-access" onsubmit={(event) => saveGifAccess(event, app)}>
            <label>GIF access
              <select value={gifAccess ?? currentAccess} onchange={(event) => { gifAccess = event.currentTarget.value; }}
                aria-describedby="gif-access-help" required disabled={busy}>
                <option value="" disabled>Choose who can use GIFs</option>
                <option value="all">All channels and DMs</option>
                <option value="channels">Selected channels</option>
              </select>
            </label>
            <p id="gif-access-help">Choose all channels and DMs to cover new conversations automatically. For selected channels, manage access from each channel’s Apps page.</p>
            <button type="submit" class="primary" disabled={busy || !gifAccess || gifAccess === currentAccess}>Save access</button>
          </form>
        {/if}
        {#if gifs && app.enabled && app.available}
          <p class="app-usage">Enter <code>/gif</code> followed by what you want to find, or choose GIFs in the composer.</p>
        {/if}
      </article>
    {/each}
  </section>
{/if}

<style>
  .app-channel-switch, .app-footer, .app-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
  .app-footer { justify-content: space-between; }
  .app-name, p { margin: 0; }
  .app-name { font-size: 16px; }
  .app-channel-switch { margin-block: 16px; }
  .app-policy { max-width: 420px; }
  .app-policy button, .gif-setup button, .gif-access button { justify-self: start; }
  .gif-access p { color: var(--muted); font-size: 13px; }
  .gif-setup :is(h3, h4) { margin: 0; }
  .gif-setup a { color: var(--brand); text-decoration: underline; }
  .request-list { list-style: none; margin: 0; padding: 0; }
  .request-list li { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; padding: 8px 0; }
  .request-list li span { color: var(--muted); display: block; font-size: 13px; }
  .app-heading { margin: 20px 0 10px; }
  .app-grid { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%, 315px),1fr)); gap: 12px; margin-block-end: 18px; }
  .app-card { display: flex; flex-direction: column; gap: 12px; min-width: 0; padding: 15px 16px; border: 1px solid var(--line); border-radius: 12px; background: var(--canvas); }
  .app-card-header { display: flex; align-items: start; gap: 12px; }
  .app-card-header p { color: var(--muted); margin-top: 4px; }
  .app-icon { display: inline-grid; flex: none; place-items: center; width: 36px; height: 36px; border: 1px solid var(--line); border-radius: 10px; }
  .app-footer { margin-top: auto; }
  .app-status { display: grid; gap: 2px; color: var(--muted); font-size: 13px; }
  .app-status:empty { display: none; }
  .app-status span { display: inline-flex; gap: 5px; align-items: center; }
  .app-usage { padding-top: 10px; border-top: 1px solid var(--line); overflow-wrap: anywhere; }
  @media (max-width: 500px) { .app-actions button, .app-channel-switch button { min-height: 40px; } }
</style>
