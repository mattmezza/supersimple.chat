function clock(seconds) {
  const elapsed = Math.floor(seconds);
  return Math.floor(elapsed / 60) + ":" + String(elapsed % 60).padStart(2, "0");
}

// The timeline clones and moves rows, so the controls follow delegated DOM events.
export function bindAudioMessages() {
  let active;
  const selector = "[data-audio-message]";
  const cardFor = audio => audio instanceof HTMLAudioElement ? audio.closest(selector) : null;

  function render(audio) {
    const card = cardFor(audio);
    if (!card) return;
    const button = card.querySelector("button");
    const slider = card.querySelector("input");
    const error = card.hasAttribute("data-failed");
    const playing = !audio.paused && !audio.ended;
    const loading = playing && audio.readyState < HTMLMediaElement.HAVE_FUTURE_DATA;
    const duration = Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : 0;
    const position = Math.min(audio.currentTime, duration);

    button.dataset.state = loading ? "loading" : playing ? "playing" : error ? "retry" : "idle";
    button.setAttribute("aria-label", loading ? "Cancel loading audio message" : playing ? "Pause audio message"
      : error ? "Retry audio message" : "Play audio message");
    slider.max = String(duration || 1);
    slider.value = String(position);
    slider.disabled = !duration || error;
    slider.style.setProperty("--audio-progress", (duration ? position / duration * 100 : 0) + "%");
    slider.setAttribute("aria-valuetext", clock(position) + " of " + clock(duration));
    card.querySelector("[data-audio-time]").textContent = loading ? "Loading audio…"
      : duration ? clock(position) + " / " + clock(duration) : "Audio message";
    card.querySelector("[data-audio-error]").hidden = !error;
  }

  function stop() {
    if (!active) return;
    const { audio } = active;
    active = undefined;
    audio.pause();
    render(audio);
  }

  document.addEventListener("click", event => {
    const button = event.target.closest("[data-audio-toggle]");
    if (!button || event.defaultPrevented) return;
    const card = button.closest(selector);
    const audio = card.querySelector("audio");
    if (active?.audio === audio && !audio.paused) {
      stop();
      return;
    }
    stop();
    const request = active = { audio };
    card.removeAttribute("data-failed");
    if (!audio.getAttribute("src") || audio.error) audio.src = card.dataset.audioMessage;
    if (audio.ended) audio.currentTime = 0;
    audio.play().catch(() => {
      if (active !== request) return;
      card.setAttribute("data-failed", "");
      stop();
    });
    render(audio);
  });

  document.addEventListener("input", event => {
    if (!event.target.matches(`${selector} input[type="range"]`)) return;
    const audio = event.target.closest(selector).querySelector("audio");
    audio.currentTime = event.target.valueAsNumber;
    render(audio);
  });

  for (const type of ["loadedmetadata", "durationchange", "playing", "pause", "timeupdate", "seeking", "seeked", "waiting", "ended", "error"]) {
    document.addEventListener(type, ({ target: audio }) => {
      const card = cardFor(audio);
      if (!card) return;
      if (type === "error") card.setAttribute("data-failed", "");
      if (type === "ended" && audio.duration > 0) audio.currentTime = 0;
      if (active?.audio === audio && (type === "ended" || type === "error")) active = undefined;
      render(audio);
    }, true);
  }

  new MutationObserver(() => {
    if (active && (!active.audio.isConnected || active.audio.parentElement.closest("[hidden], dialog:not([open])"))) stop();
  }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ["hidden", "open"] });
  window.addEventListener("pagehide", stop);
}
