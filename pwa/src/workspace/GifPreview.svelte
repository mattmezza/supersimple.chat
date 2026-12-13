<script>
  import { onMount } from "svelte";
  import GifPicker from "./GifPicker.svelte";

  let { initialQuery, load, send, close } = $props();
  let panel, pickerButton;
  let choices = [];
  let selection = $state(null);
  let busy = $state(true);
  let sending = $state(false);
  let picker = $state(false);
  let error = $state("");
  const request = new AbortController();
  const term = $derived(initialQuery.trim());

  onMount(() => {
    panel.focus({ preventScroll: true });
    randomize();
    return () => request.abort();
  });

  async function randomize() {
    error = "";
    try {
      if (!choices.length || choices[0].expires <= Date.now() / 1000) {
        busy = true;
        choices = (await load(term, 1, request.signal)).items;
      }
      const alternatives = choices.filter(choice => choice.gif.slug !== selection?.choice.gif.slug);
      const pool = alternatives.length ? alternatives : choices;
      const choice = pool[Math.floor(Math.random() * pool.length)];
      selection = choice ? { choice, term } : null;
    } catch (reason) {
      if (!request.signal.aborted) error = reason.message || "Couldn’t load GIFs.";
    } finally {
      busy = false;
    }
  }

  function choose(choice, query) {
    selection = { choice, term: query };
    error = "";
  }

  async function share() {
    if (!selection || sending) return;
    sending = true;
    error = "";
    try {
      await send(selection.choice, selection.term);
      close();
    } catch (reason) {
      error = reason.message || "Couldn’t send this GIF.";
    } finally {
      sending = false;
    }
  }
</script>

<section class="gif-preview" aria-label="GIF preview" tabindex="-1" bind:this={panel}>
  <strong>Only visible to you</strong>
  {#if selection}
    {@const choice = selection.choice}
    <figure>
      <picture>
        {#if choice.still}<source srcset={choice.still} media="(prefers-reduced-motion: reduce)">{/if}
        <img src={choice.gif.url} width={choice.gif.width} height={choice.gif.height} alt={choice.gif.title || "GIF from KLIPY"}
          referrerpolicy="no-referrer">
      </picture>
      <figcaption>{#if choice.gif.credit}{choice.gif.credit} <span aria-hidden="true">·</span> {/if}Powered by KLIPY</figcaption>
    </figure>
  {/if}
  {#if busy}<p role="status">Loading GIFs…</p>
  {:else if !selection && !error}<p role="status">No GIFs found.</p>{/if}
  {#if error}<p class="gif-error" role="alert">{error}</p>{/if}
  <div class="actions">
    {#if !busy || selection}
      <button type="button" class="secondary" onclick={randomize} disabled={busy || sending}>{selection ? "Randomize" : "Try again"}</button>
      <button type="button" class="secondary" bind:this={pickerButton} onclick={() => picker = true} disabled={busy || sending}>Open picker</button>
    {/if}
    {#if selection}
      <button type="button" class="primary" onclick={share} disabled={busy || sending}>{sending ? "Sending…" : "Send GIF"}</button>
    {/if}
    <button type="button" class="secondary cancel" onclick={close} disabled={sending}>Cancel</button>
  </div>
</section>

{#if picker}
  <GifPicker initialQuery={selection?.term ?? term} {load} send={choose} confirmLabel="Use GIF"
    close={() => { picker = false; pickerButton?.focus({ preventScroll: true }); }} />
{/if}

<style>
  .gif-preview { display: grid; justify-items: start; gap: .45rem; margin-bottom: .5rem; padding: .5rem .75rem;
    border-inline-start: 3px solid var(--brand); background: var(--soft); }
  strong, figcaption { color: var(--muted); font-size: .75rem; }
  figure, p { margin: 0; }
  img { display: block; width: auto; height: auto; max-width: 100%; max-height: min(25dvh, 10rem); border-radius: .45rem; }
  figcaption { margin-top: .2rem; }
  .actions { display: flex; flex-wrap: wrap; gap: .35rem; }
  .actions button { padding-inline: .55rem; }
  .cancel:not(:hover) { background: transparent; border-color: transparent; }
  .gif-error { color: var(--danger); }
</style>
