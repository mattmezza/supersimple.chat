<script>
  let { src, size } = $props();
</script>

<div class="message-audio" role="group" aria-label="Audio message" data-audio-message={src}>
  <audio preload="none" hidden></audio>
  <button class="message-audio-toggle" data-audio-toggle type="button" aria-label="Play audio message">
    <span aria-hidden="true"></span>
  </button>
  <div class="message-audio-body">
    <input type="range" min="0" max="1" value="0" step="any" disabled aria-label="Seek audio message">
    <div class="message-audio-meta">
      <span data-audio-time>Audio message</span>
      {#if size}<small>{size}</small>{/if}
    </div>
    <small data-audio-error role="status" hidden>Couldn’t play audio. Tap play to retry.</small>
  </div>
  <a class="message-audio-download" href={src + '?download=1'} download
    aria-label="Download audio message" title="Download audio message"><i class="icon i-download" aria-hidden="true"></i></a>
</div>
