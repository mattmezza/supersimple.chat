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
  <header class="preview-header">
    <span class="privacy"><i class="icon i-lock" aria-hidden="true"></i>Only visible to you</span>
    <button type="button" class="icon-button dismiss" aria-label="Dismiss GIF preview" title="Dismiss" onclick={close} disabled={sending}>
      <i class="icon i-x" aria-hidden="true"></i>
    </button>
  </header>
  {#if selection}
    {@const choice = selection.choice}
    <figure>
      <picture class="preview-media">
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
  {#if !busy || selection}
    <footer class="actions">
      <button type="button" class="quiet" onclick={randomize} disabled={busy || sending}>
        <i class="icon i-rotate-ccw" aria-hidden="true"></i>{selection ? "Shuffle" : "Try again"}
      </button>
      <button type="button" class="quiet" aria-haspopup="dialog" title="Browse GIFs" bind:this={pickerButton}
        onclick={() => picker = true} disabled={busy || sending}>Browse</button>
      {#if selection}
        <button type="button" class="primary send" aria-label={sending ? undefined : "Send GIF"} onclick={share} disabled={busy || sending}>
          {sending ? "Sending…" : "Send"}
        </button>
      {/if}
    </footer>
  {/if}
</section>

{#if picker}
  <GifPicker initialQuery={selection?.term ?? term} {load} send={choose} confirmLabel="Use GIF"
    close={() => { picker = false; pickerButton?.focus({ preventScroll: true }); }} />
{/if}

<style>
  .gif-preview { display: grid; gap: .375rem; inline-size: min(100%, 17rem); margin-block-end: .5rem; padding: .375rem .625rem .5rem;
    border: 1px solid var(--line-strong); border-radius: var(--panel-radius, .75rem); background: var(--canvas); }
  .preview-header { display: flex; justify-content: space-between; align-items: center; gap: .375rem; }
  .privacy { display: flex; align-items: center; gap: .375rem; color: var(--muted); font-size: .75rem; font-weight: 600; }
  .privacy .icon { font-size: .75rem; }
  .dismiss { inline-size: 1.75rem; block-size: 1.75rem; }
  .dismiss .icon { font-size: .875rem; }
  figure, p { margin: 0; }
  .preview-media { display: block; block-size: min(25dvh, 9rem); border-radius: .5rem; overflow: hidden; background: var(--soft); }
  img { display: block; inline-size: 100%; block-size: 100%; object-fit: contain; }
  figcaption { margin-block-start: .25rem; color: var(--muted-2); font-size: .6875rem; overflow-wrap: anywhere; }
  .actions { display: flex; flex-wrap: wrap; align-items: center; gap: .25rem; }
  .actions button { min-block-size: 2rem; padding: .25rem .5rem; font-size: .8125rem; }
  .quiet { display: inline-flex; align-items: center; gap: .3125rem; border-radius: .375rem; color: var(--muted); font-weight: 600; }
  .quiet .icon { font-size: .875rem; }
  .quiet:hover { background: var(--soft); color: var(--text); }
  .actions .send { margin-inline-start: auto; padding-inline: .75rem; }
  .gif-error { color: var(--danger); }
  @media (pointer: coarse) {
    .actions button { min-block-size: 2.75rem; }
    .dismiss { inline-size: 2.75rem; block-size: 2.75rem; }
  }
</style>
