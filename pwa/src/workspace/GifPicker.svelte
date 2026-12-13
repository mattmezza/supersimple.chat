<script>
  import { onMount, tick } from "svelte";

  let { initialQuery = "", load, send, close, confirmLabel = "Send GIF" } = $props();
  let dialog, search;
  let query = $state("");
  let items = $state([]);
  let next = $state(0);
  let busy = $state(false);
  let sending = $state(false);
  let selected = $state(null);
  let error = $state("");
  let term = "";
  let request;
  let timer;

  onMount(() => {
    query = initialQuery;
    dialog.showModal();
    search.focus();
    refresh(1);
    return () => {
      clearTimeout(timer);
      request?.abort();
    };
  });

  async function refresh(page) {
    request?.abort();
    const current = new AbortController();
    request = current;
    const value = query.trim();
    if (page === 1) {
      items = [];
      selected = null;
      next = 0;
    }
    busy = true;
    error = "";
    try {
      const result = await load(value, page, current.signal);
      if (current.signal.aborted) return;
      items = [...items, ...result.items];
      next = result.next;
      term = value;
    } catch (reason) {
      if (!current.signal.aborted) error = reason.message || "Couldn’t load GIFs.";
    } finally {
      if (request === current) busy = false;
    }
  }

  function waitForInput() {
    clearTimeout(timer);
    request?.abort();
    selected = null;
    busy = true;
    timer = setTimeout(() => refresh(1), 350);
  }

  async function share() {
    if (!selected || sending) return;
    sending = true;
    error = "";
    try {
      await send(selected, term);
      dialog.close();
    } catch (reason) {
      error = reason.message || "Couldn’t send this GIF.";
    } finally {
      sending = false;
    }
  }

  async function dismissSelection() {
    selected = null;
    await tick();
    search.focus();
  }
</script>

<dialog class="dialog gif-picker" aria-label="GIF picker" bind:this={dialog} onclose={close}
  oncancel={event => { if (sending) event.preventDefault(); }}>
  <header class="dialog-head">
    <h2>GIFs</h2>
    <button type="button" class="icon-button" aria-label="Close GIF picker" disabled={sending} onclick={() => dialog.close()}>
      <i class="icon i-x" aria-hidden="true"></i>
    </button>
  </header>
  <div class="dialog-content picker-content">
    <input type="search" placeholder="Search KLIPY" aria-label="Search KLIPY" maxlength="160" bind:this={search} bind:value={query}
      disabled={sending} oninput={waitForInput}>
    {#if selected}
      <figure class="chosen-gif">
        <img src={selected.gif.url} alt={selected.gif.title || "GIF from KLIPY"} referrerpolicy="no-referrer">
        {#if selected.gif.credit}<figcaption>{selected.gif.credit}</figcaption>{/if}
      </figure>
    {:else}
      <div class="gif-results" aria-label={term ? "Search results" : "Trending GIFs"} aria-busy={busy}>
        {#each items as choice}
          <button type="button" disabled={busy} aria-label={choice.gif.title || "Select GIF"} onclick={() => { selected = choice; error = ""; }}>
            <picture>
              {#if choice.still}<source srcset={choice.still} media="(prefers-reduced-motion: reduce)">{/if}
              <img src={choice.preview} alt="" loading="lazy" referrerpolicy="no-referrer">
            </picture>
            {#if choice.gif.credit}<span class="gif-credit">{choice.gif.credit}</span>{/if}
          </button>
        {/each}
      </div>
      {#if busy}<p role="status">Loading GIFs…</p>
      {:else if !error && !items.length}<p role="status">No GIFs found.</p>
      {/if}
      {#if next && !busy}<button type="button" class="secondary" onclick={() => refresh(next)}>Load more GIFs</button>{/if}
    {/if}
    {#if error}<p class="gif-error" role="alert">{error}</p>{/if}
    <footer class="gif-footer">
      <small>Powered by KLIPY</small>
      {#if selected}
        <button type="button" class="secondary" onclick={dismissSelection} disabled={sending}>Back</button>
        <button type="button" class="primary" onclick={share} disabled={sending}>{sending && confirmLabel === "Send GIF" ? "Sending…" : confirmLabel}</button>
      {/if}
    </footer>
  </div>
</dialog>

<style>
  .gif-picker { width: min(32rem, calc(100% - 2rem)); }
  .picker-content { display: grid; gap: .85rem; }
  .gif-results { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(7rem, 100%), 1fr)); gap: .4rem; max-height: min(46vh, 24rem); overflow: auto; }
  .gif-results:empty { display: none; }
  .gif-results button { position: relative; padding: 0; border: 0; border-radius: .45rem; overflow: hidden; background: var(--panel); }
  .gif-results button:focus-visible { outline-offset: -3px; }
  .gif-results img { width: 100%; aspect-ratio: 1; object-fit: cover; display: block; }
  .gif-credit { position: absolute; left: 0; right: 0; bottom: 0; padding: .25rem; background: #0009; color: white; font-size: .72rem; overflow-wrap: anywhere; }
  .chosen-gif { margin: 0; text-align: center; }
  .chosen-gif img { max-width: 100%; max-height: min(42vh, 21rem); border-radius: .45rem; }
  .gif-error { color: var(--danger); }
  .gif-footer { display: flex; align-items: center; gap: .5rem; }
  .gif-footer small { margin-inline-end: auto; color: var(--muted); font-size: .6875rem; }
</style>
