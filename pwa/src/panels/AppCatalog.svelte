<script>
  import ChannelApps from "./ChannelApps.svelte";
  import Icon from "./Icon.svelte";

  let { data: initial, route, api, confirmAction, showWebhook, toast, showApps, showChannel, gifConfig,
    selectedApp = "", appLink, showWorkspaceSettings, workspaceSettingsLink,
    channel = 0, channels = [], embedded = false } = $props();
  let saved = $state(), busy = $state(false), gifSetupOpen = $state(false), gifAccessOpen = $state(false),
    destination = $state(0), gifError = $state("");
  let gifAccess = $state();
  let data = $derived(saved || initial);
  let appNames = $derived(Object.fromEntries(data.apps.map(app => [app.key, app.name])));
  let apps = $derived([...data.apps.filter(app => app.key !== "gifs"), ...data.apps.filter(app => app.key === "gifs")]);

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
        if (await change("uninstall", { app: app.key }) && app.key === "gifs") {
          gifAccessOpen = false;
          gifAccess = undefined;
        }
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
      gifAccessOpen = true;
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

{#snippet openChannelApps()}
  <form class="app-channel-switch" onsubmit={(event) => {
    event.preventDefault();
    if (destination) void showApps(destination);
  }}>
    <label for="app-channel">Channel apps</label>
    <div>
      <select id="app-channel" bind:value={destination}>
        <option value={0}>Choose a channel</option>
        {#each channels as room (room.id)}<option value={room.id}>#{room.name}</option>{/each}
      </select>
      <button type="submit" class="secondary" disabled={!destination}><span>Open channel apps</span><Icon name="arrow-right"/></button>
    </div>
  </form>
{/snippet}

{#if channel}
  <ChannelApps {data} {route} {api} {channel} {selectedApp} {busy} {change} {confirmAction}
    {showChannel} {showApps} {appLink} {showWorkspaceSettings} {workspaceSettingsLink} />
{:else}
  <div class="apps-page" class:embedded>
  <header class="app-catalog-heading">
    {#if embedded}<h2>App catalog</h2>
    {:else}<h1 tabindex="-1">Apps</h1>{/if}
    {#if channels.length}{@render openChannelApps()}{/if}
  </header>
  <section class="app-grid" aria-label="App catalog">
    {#each apps as app (app.key)}
      {@const gifs = app.key === "gifs"}
      {@const currentAccess = app.workspace_enabled ? "all" : app.installed ? "channels" : ""}
      <article class="app-card" data-app={app.key}>
        <div class="app-card-header">
          <span class="app-icon"><Icon name={app.icon}/></span>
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
        </div>
        <div>
          <svelte:element this={embedded ? "h3" : "h2"} class="app-name">{app.name}</svelte:element>
          <p class="app-description">{app.description}</p>
        </div>
        {#if gifs && app.enabled && app.available}
          <p class="app-usage-hint">Use <code>/gif</code> or choose GIFs in the composer.</p>
        {/if}
        <div class="app-footer">
          <div class="app-actions">
            {#if gifs && data.admin}
              <button type="button" class={app.available ? "secondary" : "primary"} disabled={busy}
                aria-expanded={gifSetupOpen} onclick={toggleGifSetup}>
                {gifSetupOpen ? "Hide API key settings" : app.available ? "Manage API key" : "Set up"}
              </button>
              {#if !embedded && app.available}
                <button type="button" class="secondary" disabled={busy} aria-expanded={gifAccessOpen}
                  onclick={() => gifAccessOpen = !gifAccessOpen}>Manage access</button>
              {/if}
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
        {#if gifs && app.available && data.admin && (embedded || gifAccessOpen)}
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
      </article>
    {/each}
  </section>

  {#if data.admin}
    <div class="app-admin">
      {#if data.requests?.length}
        <section class="app-admin-section" aria-labelledby="app-requests-heading">
          <h2 id="app-requests-heading">App requests</h2>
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
        </section>
      {/if}
      <section class="app-admin-section" aria-labelledby="app-policy-heading">
        <h2 id="app-policy-heading">App installation policy</h2>
        <form class="app-policy" onsubmit={(event) => {
          event.preventDefault();
          void change("policy", { policy: new FormData(event.currentTarget).get("policy") });
        }}>
          <label for="app-policy">Who can install apps</label>
          <select id="app-policy" name="policy" value={data.policy}>
            <option value="approval">Admins approve app requests</option>
            <option value="members">Members can install apps</option>
          </select>
          <button type="submit" class="primary" disabled={busy}>Save policy</button>
        </form>
      </section>
    </div>
  {/if}
  </div>
{/if}

<style>
  .apps-page { width: min(100%, 70rem); margin-inline: auto; container-type: inline-size; }
  .apps-page.embedded { margin-inline: 0; }
  .app-catalog-heading {
    display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 1.25rem 2rem;
    margin-bottom: 1.25rem; padding: clamp(1rem, 4cqi, 2.75rem);
    background: linear-gradient(116deg, var(--brand-soft), var(--soft) 82%);
    border: 1px solid var(--brand-line); border-radius: var(--panel-radius, 14px);
  }
  .embedded .app-catalog-heading { padding: 0; border: 0; background: none; }
  .app-catalog-heading h1 { margin: 0; font-size: clamp(2rem, 6cqi, 3.15rem); line-height: 1; }
  .app-catalog-heading h2, .app-admin h2, p { margin: 0; }
  .app-channel-switch { display: grid; gap: .375rem; min-width: 0; }
  .app-channel-switch label, .app-policy label { font-size: .8125rem; font-weight: 650; }
  .app-channel-switch > div, .app-policy { display: flex; align-items: center; flex-wrap: wrap; gap: .5rem; }
  .app-channel-switch select { width: clamp(9rem, 25cqi, 15rem); }
  .app-channel-switch button { display: inline-flex; align-items: center; gap: .45rem; }
  .app-channel-switch button :global(.icon) { font-size: .875rem; }
  .app-grid {
    display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: start;
    gap: 1rem; margin-block-end: 1.5rem;
  }
  .app-card {
    --app-tint: var(--brand);
    display: flex; flex-direction: column; gap: .875rem; min-width: 0; min-height: 14rem;
    padding: clamp(1rem, 3cqi, 1.5rem); background: var(--canvas);
    border: 1px solid var(--line); border-radius: var(--panel-radius, 14px);
  }
  .app-card[data-app="rss"] { --app-tint: #df7d38; }
  .app-card[data-app="reminders"] { --app-tint: #338a77; }
  .app-card[data-app="webhooks"] { --app-tint: #4778d2; }
  .app-card[data-app="gifs"] { --app-tint: #a056cc; }
  .app-card-header { display: flex; justify-content: space-between; align-items: start; gap: .75rem; }
  .app-name { margin: 0 0 .3rem; font: 750 1.2rem var(--display-font); }
  .app-description { color: var(--muted); line-height: 1.4; }
  .app-icon {
    display: grid; flex: none; place-items: center; width: 3rem; height: 3rem;
    border: 1px solid color-mix(in srgb, var(--app-tint) 28%, var(--line));
    border-radius: var(--control-radius, 10px); background: color-mix(in srgb, var(--app-tint) 15%, var(--canvas));
    color: color-mix(in srgb, var(--app-tint) 65%, var(--text)); font-size: 1.3rem;
  }
  .app-status { display: grid; justify-items: end; gap: .35rem; color: var(--muted); font-size: .75rem; }
  .app-status:empty, .app-footer:has(.app-actions:empty) { display: none; }
  .app-status span {
    display: inline-flex; align-items: center; gap: .3rem; padding: .3rem .5rem; border-radius: var(--control-radius, 5px);
    background: var(--soft); line-height: 1.25;
  }
  .app-status :global(.icon) { color: var(--brand-ink); }
  .app-footer { margin-top: auto; }
  .app-actions { display: flex; align-items: center; flex-wrap: wrap; gap: .45rem; }
  .app-actions button { padding-inline: .65rem; font-size: .875rem; }
  .app-usage { padding-top: .875rem; border-top: 1px solid var(--line); overflow-wrap: anywhere; }
  .app-usage-hint { color: var(--muted); font-size: .8125rem; }
  .gif-setup button, .gif-access button { justify-self: start; }
  .gif-access p { color: var(--muted); font-size: 13px; }
  .gif-setup :is(h3, h4) { margin: 0; }
  .gif-setup a { color: var(--brand); text-decoration: underline; }
  .app-admin { display: grid; gap: .75rem; }
  .app-admin-section { padding: 1rem; border: 1px solid var(--line); border-radius: var(--panel-radius, 12px); background: var(--soft); }
  .app-admin h2 { margin-bottom: .5rem; }
  .app-policy label { flex-basis: 100%; }
  .app-policy select { width: min(100%, 21rem); }
  .request-list { list-style: none; margin: 0; padding: 0; }
  .request-list li { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: .5rem; padding-block: .5rem; }
  .request-list li + li { border-top: 1px solid var(--line); }
  .request-list li span { color: var(--muted); display: block; font-size: 13px; }
  @container (max-width: 38rem) {
    .app-grid { grid-template-columns: minmax(0, 1fr); }
    .app-card { min-height: 0; }
    .app-channel-switch, .app-channel-switch select { width: 100%; }
    .app-channel-switch > div { display: grid; grid-template-columns: minmax(0, 1fr); }
    .app-channel-switch button { justify-self: start; }
  }
  @media (pointer: coarse) { .app-actions button, .app-channel-switch button { min-height: 44px; } }
</style>
