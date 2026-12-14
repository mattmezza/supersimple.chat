<script>
  import { onMount, tick } from "svelte";

  const batchSize = 9;
  let { initialQuery = "", load, send, close, confirmLabel = "Send GIF" } = $props();
  let dialog, search, results;
  let query = $state("");
  let items = $state([]);
  let shown = $state(batchSize);
  let next = $state(0);
  let busy = $state(false);
  let sending = $state(false);
  let selected = $state(null);
  let error = $state("");
  let term = "";
  let request;
  let timer;
  let browseScroll = 0;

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
      shown = batchSize;
      browseScroll = 0;
      if (results) results.scrollTop = 0;
      selected = null;
      next = 0;
    }
    busy = true;
    error = "";
    try {
      const result = await load(value, page, current.signal);
      if (current.signal.aborted) return false;
      items = [...items, ...result.items];
      next = result.next;
      term = value;
      return true;
    } catch (reason) {
      if (!current.signal.aborted) error = reason.message || "Couldn’t load GIFs.";
      return false;
    } finally {
      if (request === current) busy = false;
    }
  }

  async function loadMore() {
    const firstNew = Math.min(shown, items.length);
    if (firstNew === items.length && !(await refresh(next))) return;
    if (firstNew === items.length) return;
    shown = firstNew + batchSize;
    await tick();
    const tile = results?.children[firstNew];
    if (tile) results.scrollTop = tile.offsetTop;
  }

  function select(choice) {
    browseScroll = results.scrollTop;
    selected = choice;
    error = "";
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
    if (results) results.scrollTop = browseScroll;
    search.focus({ preventScroll: true });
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
      <div class="gif-results" aria-label={term ? "Search results" : "Trending GIFs"} aria-busy={busy} bind:this={results}>
        {#each items.slice(0, shown) as choice}
          <button type="button" disabled={busy} aria-label={choice.gif.title || "Select GIF"} onclick={() => select(choice)}>
            <picture>
              {#if choice.still}<source srcset={choice.still} media="(prefers-reduced-motion: reduce)">{/if}
              <img src={choice.preview} alt="" loading="lazy" referrerpolicy="no-referrer">
            </picture>
          </button>
        {/each}
      </div>
      {#if busy}<p role="status">Loading GIFs…</p>
      {:else if !error && !items.length}<p role="status">No GIFs found.</p>
      {/if}
    {/if}
    {#if error}<p class="gif-error" role="alert">{error}</p>{/if}
    <footer class="gif-footer">
      <small>Powered by KLIPY</small>
      {#if selected}
        <button type="button" class="secondary" onclick={dismissSelection} disabled={sending}>Back</button>
        <button type="button" class="primary" onclick={share} disabled={sending}>{sending && confirmLabel === "Send GIF" ? "Sending…" : confirmLabel}</button>
      {:else if shown < items.length || next}
        <button type="button" class="secondary" onclick={loadMore} disabled={busy}>Load more GIFs</button>
      {/if}
    </footer>
  </div>
</dialog>

<style>
  .gif-picker { width: min(34rem, calc(100% - 1.25rem)); }
  .gif-picker[open] { display: flex; flex-direction: column; overflow: hidden; }
  .dialog-head { flex: none; }
  .picker-content { display: flex; flex-direction: column; gap: .75rem; min-block-size: 0; overflow: auto; container-type: inline-size; }
  .picker-content > :not(.gif-results) { flex: none; }
  .picker-content p { margin: 0; }
  .gif-results {
    --gif-gap: .5rem;
    position: relative; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); align-content: start;
    gap: var(--gif-gap); min-block-size: 0; max-block-size: min(62dvh, calc(75cqi + var(--gif-gap) / 2));
    overflow: auto; scrollbar-width: thin;
  }
  .gif-results:empty { display: none; }
  .gif-results button {
    position: relative; aspect-ratio: 4 / 3; min-inline-size: 0; padding: 0; border: 0;
    border-radius: .45rem; overflow: hidden; background: var(--soft);
  }
  .gif-results button:focus-visible { outline-offset: -3px; }
  .gif-results picture { position: absolute; inset: 0; }
  .gif-results img { display: block; inline-size: 100%; block-size: 100%; object-fit: contain; }
  .chosen-gif { margin: 0; text-align: center; }
  .chosen-gif img { max-width: 100%; max-height: min(42vh, 21rem); border-radius: .45rem; }
  .gif-error { color: var(--danger); }
  .gif-footer { display: flex; align-items: center; gap: .5rem; }
  .gif-footer small { margin-inline-end: auto; color: var(--muted); font-size: .6875rem; }
</style>
