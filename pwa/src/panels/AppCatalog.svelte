<script>
  import AppConfiguration from "./AppConfiguration.svelte";
  import DataBox from "./DataBox.svelte";
  import Icon from "./Icon.svelte";

  let { data: initial, route, api, confirmAction, showWebhook, toast, showApps, showChannel, gifConfig,
    channel = 0, channels = [], embedded = false } = $props();
  let saved = $state(), busy = $state(false), configuration = $state(""), destination = $state(0), gifError = $state("");
  let data = $derived(saved || initial);
  let appNames = $derived(Object.fromEntries(data.apps.map(app => [app.key, app.name])));

  async function change(action, fields = {}) {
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
      "Uninstall app", () => change("uninstall", { app: app.key }));
  }

  function disable(app) {
    if (app.key === "reminders") {
      confirmAction("Disable reminders in this channel?", "Scheduled messages for this channel will be canceled.",
        "Disable reminders", () => change("disable", { app: app.key }));
      return;
    }
    const removeWebhooks = app.key === "webhooks" && data.webhooks?.length;
    const description = removeWebhooks ? "Webhook URLs created for this app in the channel will stop working."
      : "This removes the channel’s app permission.";
    confirmAction(`Remove channel access for ${app.name}?`, description,
      "Remove channel access", () => change("disable", { app: app.key }));
  }

  async function createWebhook(event) {
    event.preventDefault();
    const form = event.currentTarget;
    if (await change("webhook-create", { app: "webhooks", name: new FormData(form).get("name") })) form.reset();
  }

  function removeWebhook(webhook) {
    confirmAction(`Remove ${webhook.name}?`, "This webhook URL will stop working immediately.", "Remove webhook",
      () => change("webhook-delete", { app: "webhooks", id: webhook.id }));
  }

  function toggleGifSetup() {
    gifError = "";
    configuration = configuration === "gifs" ? "" : "gifs";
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
      configuration = "";
      toast("Klipy API key saved.");
    } catch (error) {
      gifError = error.message;
    } finally { busy = false; }
  }
</script>

{#if !embedded}
  <div class="page-head app-page-head">
    <div>
      <h1 tabindex="-1">{channel ? `Apps in #${data.channel_name}` : "Apps"}</h1>
      {#if channel}<button class="app-back" type="button" onclick={() => showChannel(channel)}><Icon name="arrow-left"/> Back to channel</button>{/if}
    </div>
    {#if channel}<button type="button" class="secondary" onclick={() => showApps(0)}>Workspace apps</button>{/if}
  </div>
{/if}

{#if !channel && data.admin}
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

{#if !channel && channels.length}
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
    {@const canInstall = gifs ? data.admin : data.can_install}
    {@const canEnable = gifs ? data.admin : data.can_enable}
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
            {#if app.installed}<span>{channel ? "Installed in workspace" : "Installed"}</span>{/if}
            <span>Requires setup</span>
          {:else if app.key === "reminders" && !channel}<span><Icon name="check"/> Enabled by default</span>
          {:else if app.key === "reminders" && !app.enabled}<span>Disabled in this channel</span>
          {:else if app.workspace_enabled}<span><Icon name="check"/> Enabled across workspace</span>
          {:else if channel && app.granted}<span><Icon name="check"/> Enabled in this channel</span>
          {:else if app.installed}<span>{channel ? "Installed in workspace" : "Installed"}</span>
          {/if}
          {#if app.requested}<span><Icon name="clock"/> Pending approval</span>
          {:else if app.request_status === "denied"}<span>Request declined</span>
          {:else if app.request_status === "approved"}<span>Request approved</span>{/if}
        </div>
        <div class="app-actions">
          {#if gifs && data.admin}
            <button type="button" class={app.available ? "secondary" : "primary"} disabled={busy}
              aria-expanded={configuration === app.key} onclick={toggleGifSetup}>
              {configuration === app.key ? "Hide GIF settings" : app.available ? "GIF settings" : "Set up"}
            </button>
          {/if}
          {#if channel}
            {#if app.granted && data.can_manage}
              <button type="button" class="secondary" disabled={busy} onclick={() => disable(app)}>
                {app.key === "reminders" ? "Disable in channel" : "Remove channel access"}</button>
            {:else if app.key === "reminders" && !app.enabled && data.can_manage}
              <button type="button" class="primary" disabled={busy} onclick={() => change("enable", { app: app.key })}>Enable in channel</button>
            {:else if app.key !== "reminders" && app.available && !app.enabled}
              {#if app.installed && canEnable}
                <button type="button" class="primary" disabled={busy} onclick={() => change("enable", { app: app.key })}>Enable in channel</button>
              {:else if !app.installed && canInstall && canEnable}
                <button type="button" class="primary" disabled={busy} onclick={() => change("install", { app: app.key })}>Install and enable</button>
              {:else if data.can_request && !app.requested}
                <button type="button" class="secondary" disabled={busy} onclick={() => change("request", { app: app.key })}>Request for channel</button>
              {/if}
            {/if}
            {#if app.enabled && data.can_configure && (app.key === "rss" || app.key === "reminders" || (app.key === "webhooks" && data.admin))}
              <button type="button" class="secondary" aria-expanded={configuration === app.key}
                onclick={() => configuration = configuration === app.key ? "" : app.key}>{configuration === app.key ? "Hide settings" : "Configure"}</button>
            {/if}
          {:else if app.key !== "reminders" && app.installed && data.admin}
            {#if app.key === "gifs" && (app.available || app.workspace_enabled)}
              <button type="button" class="secondary" disabled={busy} onclick={() => change(app.workspace_enabled ? "workspace-disable" : "workspace-enable", { app: app.key })}>
                {app.workspace_enabled ? "Remove workspace access" : "Enable across workspace"}
              </button>
            {/if}
            <button type="button" class="secondary" disabled={busy} onclick={() => uninstall(app)}>Uninstall</button>
          {:else if !app.installed && app.available}
            {#if canInstall}
              <button type="button" class="primary" disabled={busy} onclick={() => change("install", { app: app.key })}>Install</button>
            {:else if data.can_request && !app.requested}
              <button type="button" class="secondary" disabled={busy} onclick={() => change("request", { app: app.key })}>Request app</button>
            {/if}
          {/if}
        </div>
      </div>
      {#if gifs && configuration === app.key && data.admin}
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
      {#if gifs && app.enabled && app.available}
        <p class="app-usage">Enter <code>/gif</code> followed by what you want to find, or choose GIFs in the composer.</p>
      {/if}
      {#if app.enabled && configuration === app.key && (app.key === "rss" || app.key === "reminders")}
        <div class="app-usage"><AppConfiguration app={app.key} {confirmAction}
          request={(fields, options) => api(`${route}/${app.key}/configuration`, fields, options)} /></div>
      {:else if app.enabled && configuration === "webhooks" && app.key === "webhooks" && data.admin}
        <div class="app-usage">
          {#if data.webhooks?.length}
            <ul class="request-list">
              {#each data.webhooks as webhook (webhook.id)}
                <li>
                  <div><strong>{webhook.name}</strong>{#if !webhook.enabled}<span>Disabled</span>{/if}</div>
                  <button type="button" class="secondary" disabled={busy} onclick={() => removeWebhook(webhook)}>Remove webhook</button>
                </li>
              {/each}
            </ul>
          {/if}
          <form class="form-stack webhook-form" onsubmit={createWebhook}>
            <label>Webhook name<input type="text" name="name" maxlength="80" required /></label>
            <button type="submit" class="primary" disabled={busy}><Icon name="plus"/> Create webhook</button>
          </form>
        </div>
      {/if}
    </article>
  {/each}
</section>

<style>
  .app-page-head, .app-channel-switch, .app-footer, .app-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
  .app-page-head, .app-footer { justify-content: space-between; }
  .app-page-head h1, .app-name, p { margin: 0; }
  .app-name { font-size: 16px; }
  .app-page-head .app-back { display: inline-flex; align-items: center; gap: 6px; margin-top: 4px; color: var(--muted); }
  .app-channel-switch { margin-block: 16px; }
  .app-policy { max-width: 420px; }
  .app-policy button, .webhook-form button, .gif-setup button { justify-self: start; }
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
