<script>
  import AppConfiguration from "./AppConfiguration.svelte";
  import DataBox from "./DataBox.svelte";
  import Icon from "./Icon.svelte";
  import { modified } from "./presentation.js";

  let { data, route, api, channel, selectedApp, busy, change, confirmAction,
    showChannel, showApps, appLink, showWorkspaceSettings, workspaceSettingsLink } = $props();
  const selected = $derived(data.apps.find(app => app.key === selectedApp));
  const title = $derived(`Apps in #${data.channel_name}`);

  function follow(event, open) {
    if (modified(event)) return;
    event.preventDefault();
    void open();
  }

  function accessStatus(app) {
    if (!app.available) return "Requires setup";
    if (app.workspace_enabled) return "Enabled in all channels and DMs";
    if (app.granted) return "Enabled in this channel";
    if (app.key === "reminders") return "Disabled in this channel";
    if (app.installed) return "Installed in workspace";
    return "Available";
  }

  function disable(app) {
    if (app.key === "reminders") {
      confirmAction("Disable reminders in this channel?", "Scheduled messages for this channel will be canceled.",
        "Disable reminders", () => change("disable", { app: app.key }));
      return;
    }
    const description = app.key === "webhooks" && data.webhooks?.length
      ? "Webhook URLs created for this app in the channel will stop working."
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
</script>

{#snippet appIcon(app)}
  <span class="app-icon" data-icon={app.key}><Icon name={app.icon}/></span>
{/snippet}

{#snippet status(app, pending = false)}
  <span class="app-status" class:enabled={app.enabled && !pending} class:attention={!app.available || pending}>
    {#if pending}<Icon name="clock"/> Pending approval
    {:else if app.enabled}<Icon name="check"/> {accessStatus(app)}
    {:else if !app.available}<Icon name="settings"/> {accessStatus(app)}
    {:else}{accessStatus(app)}{/if}
  </span>
{/snippet}

<div class="channel-apps" class:detail={selected} data-app={selected?.key}>
  {#if selected}
    {@const gifs = selected.key === "gifs"}
    {@const canInstall = gifs ? data.admin : data.can_install}
    {@const canEnable = gifs ? data.admin : data.can_enable}
    <a class="app-back" href={appLink(channel)} onclick={(event) => follow(event, () => showApps(channel))}>
      <Icon name="arrow-left"/> {title}
    </a>
    <header class="app-header">
      {@render appIcon(selected)}
      <div>
        <h1 tabindex="-1">{selected.name}</h1>
        <p>{selected.description}</p>
      </div>
    </header>

    <section class="app-access" aria-labelledby="channel-app-access">
      <div class="access-copy">
        <h2 id="channel-app-access">Channel access</h2>
        <div class="access-status">
          {@render status(selected)}
          {#if selected.requested}<small>Pending approval</small>
          {:else if selected.request_status === "denied"}<small>Request declined</small>
          {:else if selected.request_status === "approved"}<small>Request approved</small>{/if}
        </div>
        {#if gifs && !selected.available}<p>A workspace admin needs to add a Klipy API key.</p>{/if}
      </div>
      <div class="access-actions">
        {#if gifs && !selected.available && data.admin}
          <a class="primary" href={workspaceSettingsLink} onclick={(event) => follow(event, showWorkspaceSettings)}>Open workspace settings</a>
        {/if}
        {#if selected.granted && !selected.workspace_enabled && data.can_manage}
          <button type="button" class="secondary" disabled={busy} onclick={() => disable(selected)}>
            {selected.key === "reminders" ? "Disable in channel" : "Remove channel access"}
          </button>
        {:else if selected.key === "reminders" && !selected.enabled && data.can_manage}
          <button type="button" class="primary" disabled={busy} onclick={() => change("enable", { app: selected.key })}>Enable in channel</button>
        {:else if selected.key !== "reminders" && selected.available && !selected.enabled}
          {#if selected.installed && canEnable}
            <button type="button" class="primary" disabled={busy} onclick={() => change("enable", { app: selected.key })}>Enable in channel</button>
          {:else if !selected.installed && canInstall && canEnable}
            <button type="button" class="primary" disabled={busy} onclick={() => change("install", { app: selected.key })}>Install and enable</button>
          {:else if data.can_request && !selected.requested}
            <button type="button" class="secondary" disabled={busy} onclick={() => change("request", { app: selected.key })}>Request for channel</button>
          {/if}
        {/if}
      </div>
    </section>

    {#if selected.enabled && data.can_configure && (selected.key === "rss" || selected.key === "reminders")}
      <AppConfiguration app={selected.key} {confirmAction}
        request={(fields, options) => api(`${route}/${selected.key}/configuration`, fields, options)} />
    {:else if selected.enabled && selected.key === "webhooks" && data.can_configure && data.admin}
      <DataBox title="Webhooks in this channel">
        {#if data.webhooks?.length}
          <ul class="webhook-list">
            {#each data.webhooks as webhook (webhook.id)}
              <li>
                <div><strong>{webhook.name}</strong>{#if !webhook.enabled}<small>Disabled</small>{/if}</div>
                <button type="button" class="secondary" disabled={busy} onclick={() => removeWebhook(webhook)}>Remove webhook</button>
              </li>
            {/each}
          </ul>
        {:else}
          <p>No webhooks in this channel yet.</p>
        {/if}
      </DataBox>
      <DataBox title="Create a webhook">
        <form class="form-stack webhook-form" onsubmit={createWebhook}>
          <label>Webhook name<input type="text" name="name" maxlength="80" required /></label>
          <button type="submit" class="primary" disabled={busy}><Icon name="plus"/> Create webhook</button>
        </form>
      </DataBox>
    {:else if gifs && selected.enabled}
      <DataBox title="Share a GIF">
        <p>Enter <code>/gif</code> followed by what you want to find, or choose GIFs in the composer.</p>
      </DataBox>
    {/if}
    {#if gifs && selected.available && data.admin}
      <a class="settings-link" href={workspaceSettingsLink} onclick={(event) => follow(event, showWorkspaceSettings)}>
        <Icon name="settings"/> Manage workspace GIF settings
      </a>
    {/if}
  {:else}
    <header class="catalog-header">
      <div>
        <button type="button" class="app-back" onclick={() => showChannel(channel)}><Icon name="arrow-left"/> Back to channel</button>
        <h1 tabindex="-1">{title}</h1>
      </div>
      <a class="secondary" href={appLink(0)} onclick={(event) => follow(event, () => showApps(0))}>Workspace apps</a>
    </header>
    <nav aria-label={title}>
      <ul class="app-list">
        {#each data.apps as app (app.key)}
          <li data-app={app.key}>
            <a href={appLink(channel, app.key)} onclick={(event) => follow(event, () => showApps(channel, app.key))}>
              {@render appIcon(app)}
              <div class="app-copy"><strong>{app.name}</strong><p>{app.description}</p></div>
              <div class="row-status">{@render status(app, app.requested)}</div>
              <span class="row-arrow"><Icon name="chevron-right"/></span>
            </a>
          </li>
        {/each}
      </ul>
    </nav>
  {/if}
</div>

<style>
  .channel-apps { max-width: 900px; }
  .channel-apps.detail { max-width: 760px; }
  .catalog-header, .app-header, .app-access { display: flex; align-items: center; gap: 16px; }
  .catalog-header { flex-wrap: wrap; justify-content: space-between; margin-bottom: 20px; }
  .catalog-header h1, .app-header h1, .app-access h2 { margin: 0; }
  .app-header { margin: 16px 0 22px; }
  .app-header p, .app-copy p, .access-copy p { margin: 3px 0 0; }
  .app-back, .settings-link { display: inline-flex; align-items: center; gap: 6px; font-size: 14px; font-weight: 650; color: var(--muted); }
  .app-back { margin-bottom: 7px; }
  .app-back:hover, .settings-link:hover { color: var(--brand); text-decoration: underline; }
  .app-list, .webhook-list { margin: 0; padding: 0; list-style: none; }
  .app-list { border: 1px solid var(--line); border-radius: 14px; }
  .app-list li + li { border-top: 1px solid var(--line); }
  .app-list a { display: grid; grid-template-columns: auto minmax(0, 1fr) auto auto; align-items: center; gap: 14px; padding: 14px 16px; }
  .app-list a:hover { background: var(--soft); }
  .app-list li:first-child a { border-radius: 13px 13px 0 0; }
  .app-list li:last-child a { border-radius: 0 0 13px 13px; }
  .app-copy p { font-size: 14px; }
  .app-icon { display: inline-grid; place-items: center; width: 42px; height: 42px; flex: none; border-radius: 11px; }
  .app-header .app-icon { width: 54px; height: 54px; border-radius: 14px; }
  .app-header .app-icon :global(.icon) { font-size: 25px; }
  .app-icon[data-icon="rss"] { background: #ffe9d4; color: #884511; }
  .app-icon[data-icon="reminders"] { background: #e9dcfd; color: #57368c; }
  .app-icon[data-icon="gifs"] { background: #dceaff; color: #2e548d; }
  .app-icon[data-icon="webhooks"] { background: #d4eee9; color: #215e56; }
  .app-status { display: inline-flex; align-items: center; gap: 5px; border-radius: 99px; padding: 3px 9px; background: var(--soft-2); color: var(--muted); font-size: 12px; font-weight: 650; }
  .app-status :global(.icon) { font-size: 13px; }
  .app-status.enabled { background: var(--brand-soft); color: var(--brand-ink); }
  .app-status.attention { background: color-mix(in srgb, #d49a32 17%, var(--canvas)); color: var(--text); }
  .row-arrow { color: var(--muted-2); }
  .app-access { justify-content: space-between; flex-wrap: wrap; padding: 15px 17px; border: 1px solid var(--line); border-radius: 12px; margin-bottom: 14px; }
  .access-status { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-top: 7px; }
  .access-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
  .access-actions:empty { display: none; }
  .access-status small, .webhook-list small { color: var(--muted); }
  .webhook-list li { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; padding: 10px 0; overflow-wrap: anywhere; }
  .webhook-list li + li { border-top: 1px solid var(--line); }
  .webhook-list small { display: block; }
  .webhook-form { max-width: 34rem; }
  .webhook-form button { justify-self: start; }
  @media (max-width: 650px) {
    .app-list a { grid-template-columns: auto minmax(0, 1fr) auto; column-gap: 10px; row-gap: 5px; padding: 12px; }
    .app-list .app-icon { grid-row: 1 / span 2; align-self: start; }
    .row-status { grid-column: 2; grid-row: 2; }
    .row-arrow { grid-column: 3; grid-row: 1 / span 2; }
  }
</style>
