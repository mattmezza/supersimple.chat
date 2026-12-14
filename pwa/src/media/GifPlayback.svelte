<script>
  import { playGifs } from "./gif-playback.js";

  let { gif, poster, lazy = false } = $props();
  const title = $derived(gif.title || "GIF from KLIPY");
  const still = $derived(poster || gif.poster);
</script>

<div class="gif-playback" style:--media-ratio={gif.width + " / " + gif.height}
  data-gif-player data-gif-url={gif.url} data-gif-poster={still} data-gif-title={title}>
  <img src={$playGifs ? gif.url : still} width={gif.width} height={gif.height} alt={$playGifs ? title : ""}
    hidden={!$playGifs && !still} loading={lazy ? "lazy" : undefined} referrerpolicy="no-referrer">
  <button class="gif-playback-button" type="button" aria-label={'Play GIF: ' + title} hidden={$playGifs} data-gif-toggle>
    <span class="gif-play-label"><i class="gif-control-icon" aria-hidden="true"></i><span>Play GIF</span></span>
  </button>
</div>

<style>
  .gif-playback { position: relative; aspect-ratio: var(--media-ratio, 4 / 3); background: var(--soft); }
  .gif-playback img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: contain; }
  .gif-playback-button { position: absolute; inset: 0; display: grid; place-items: center; padding: 0; }
  .gif-playback-button:focus-visible { outline-offset: -3px; }
  .gif-playback-button[data-playing="true"] .gif-play-label { position: absolute; right: .375rem; bottom: .375rem; }
  .gif-playback-button[data-playing="true"] .gif-play-label span { display: none; }
</style>
