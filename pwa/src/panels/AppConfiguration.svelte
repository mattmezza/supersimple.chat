<script>
  import { onMount } from "svelte";
  import DataBox from "./DataBox.svelte";
  import Icon from "./Icon.svelte";
  import Loading from "../workspace/Loading.svelte";

  let { app, request, confirmAction } = $props();
  let configuration = $state(), error = $state(""), busy = $state(false);
  const rss = $derived(app === "rss");
  const date = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });
  const repeats = { daily: "Every day", weekdays: "Weekdays", weekly: "Every week" };
  const statuses = { pending: "Checking feed", error: "Feed unavailable" };

  async function load(signal) {
    error = "";
    try { configuration = await request(undefined, { signal }); }
    catch (reason) { if (reason.name !== "AbortError") error = reason.message; }
  }

  onMount(() => {
    const controller = new AbortController();
    void load(controller.signal);
    return () => controller.abort();
  });

  async function save(data) {
    busy = true;
    error = "";
    try {
      configuration = await request(data);
      return true;
    } catch (reason) {
      error = reason.message;
      return false;
    } finally { busy = false; }
  }

  async function create(event) {
    event.preventDefault();
    const form = event.currentTarget, fields = new FormData(form);
    const data = rss ? { url: fields.get("url") } : {
      body: fields.get("body"), due: Math.round(new Date(fields.get("due")).getTime() / 1000), repeat: fields.get("repeat"),
    };
    if (await save({ action: "create", ...data })) form.reset();
  }

  function remove(id) {
    const label = rss ? "Remove feed" : "Cancel reminder";
    confirmAction(label, rss ? "New items from this feed will stop posting in this channel."
      : "This reminder will stop posting in this channel.", label, () => save({ action: "remove", id }));
  }
</script>

<DataBox title={rss ? "Feeds in this channel" : "Upcoming reminders"}>
  {#snippet actions()}
    {#if rss && configuration?.entries.some(entry => entry.status !== "active")}
      <button type="button" class="secondary" disabled={busy} onclick={() => load()}><Icon name="rotate-ccw"/> Refresh feeds</button>
    {/if}
  {/snippet}
  {#if error}
    <p role="alert">{error}</p>
    {#if !configuration}<button class="secondary" type="button" onclick={() => load()}>Try again</button>{/if}
  {/if}
  {#if configuration}
    {#if configuration.entries.length}
      <ul aria-label={rss ? "RSS feeds" : "Channel reminders"}>
        {#each configuration.entries as entry (entry.id)}
          <li>
            <div>
              <strong>{rss ? (entry.title || entry.url) : entry.body}</strong>
              {#if rss}
                {#if entry.title}<small>{entry.url}</small>{/if}
                {#if statuses[entry.status]}<small>{statuses[entry.status]}</small>{/if}
              {:else}
                <small>{date.format(new Date(entry.due * 1000))}{entry.repeat ? ` · ${repeats[entry.repeat]}` : ""}</small>
              {/if}
            </div>
            {#if entry.can_remove}
              <button class="secondary" type="button" disabled={busy} onclick={() => remove(entry.id)}>
                {rss ? "Remove feed" : "Cancel reminder"}
              </button>
            {/if}
          </li>
        {/each}
      </ul>
    {:else}
      <p>{rss ? "No feeds in this channel yet." : "No upcoming reminders in this channel."}</p>
    {/if}
  {:else if !error}
    <Loading label={rss ? "Loading feeds…" : "Loading reminders…"} />
  {/if}
</DataBox>

{#if configuration?.can_create}
  <DataBox title={rss ? "Add a feed" : "Schedule a reminder"}>
    <form class="form-stack" onsubmit={create}>
      {#if rss}
        <label>Feed URL<input name="url" type="url" required maxlength="2048" placeholder="https://example.com/feed.xml" /></label>
      {:else}
        <label>Reminder message<textarea name="body" required maxlength="2000" rows="3"></textarea></label>
        <div class="reminder-timing">
          <label>Date and time<input name="due" type="datetime-local" required /></label>
          <div class="repeat-field">
            <label for="channel-reminder-repeat">Repeat</label>
            <select id="channel-reminder-repeat" name="repeat">
              <option value="">Does not repeat</option>
              {#each Object.entries(repeats) as [value, label]}<option {value}>{label}</option>{/each}
            </select>
          </div>
        </div>
      {/if}
      <button class="primary" type="submit" disabled={busy}><Icon name="plus"/> {rss ? "Add feed" : "Schedule reminder"}</button>
    </form>
  </DataBox>
{/if}

<style>
  p, ul { margin: 0; }
  ul { padding: 0; list-style: none; }
  li { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 10px 0; }
  li + li { border-top: 1px solid var(--line); }
  li div { min-width: 0; overflow-wrap: anywhere; white-space: pre-wrap; }
  small { display: block; margin-top: 2px; color: var(--muted); }
  [role="alert"] { color: var(--danger); }
  form.form-stack { max-width: 36rem; }
  .reminder-timing { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 12px; }
  .reminder-timing label { min-width: 0; }
  .repeat-field { display: grid; align-content: start; gap: 5px; min-width: 0; }
  .reminder-timing :is(input, select) { width: 100%; min-width: 0; max-width: none; }
  button { justify-self: start; }
  li button { flex: none; }
  @media (max-width: 500px) {
    li { flex-wrap: wrap; }
    .reminder-timing { grid-template-columns: minmax(0, 1fr); }
  }
</style>
