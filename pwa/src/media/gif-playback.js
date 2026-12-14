import { derived, readable, writable } from "svelte/store";
import { loadAttachmentImage } from "../timeline/image-preview.js";

export const gifAutoplay = writable(true);
const reducedMotion = readable(false, set => {
  const query = matchMedia("(prefers-reduced-motion: reduce)");
  const update = () => set(query.matches);
  update();
  query.addEventListener("change", update);
  return () => query.removeEventListener("change", update);
});

export const playGifs = derived([gifAutoplay, reducedMotion], ([$gifAutoplay, $reducedMotion]) => $gifAutoplay && !$reducedMotion);

function renderPlayer(player, autoplay, playing = false) {
  const button = player.querySelector("button"), image = player.querySelector("img");
  const { gifUrl, gifPoster, gifTitle } = player.dataset;
  const source = autoplay || playing ? gifUrl : gifPoster;
  button.hidden = autoplay;
  button.dataset.playing = String(playing);
  button.setAttribute("aria-label", (playing ? "Pause GIF: " : "Play GIF: ") + gifTitle);
  image.alt = autoplay ? gifTitle : "";
  image.hidden = !source;
  if (source && image.getAttribute("src") !== source) image.src = source;
  else if (!source) image.removeAttribute("src");
}

// Timeline rows are cloned and moved between pages, so their playback controls use DOM events.
export function toggleGifPlayback(button) {
  renderPlayer(button.closest("[data-gif-player]"), false, button.dataset.playing !== "true");
}

export function updateGifPlayback(autoplay) {
  for (const player of document.querySelectorAll("[data-gif-player]")) renderPlayer(player, autoplay);
  for (const preview of document.querySelectorAll("[data-uploaded-gif]")) {
    const image = preview.querySelector("img");
    const label = preview.querySelector(".gif-play-label");
    preview.classList.toggle("paused-gif", !autoplay);
    preview.setAttribute("aria-label", `${autoplay ? "Preview" : "Play"} ${preview.dataset.name}`);
    image.hidden = !autoplay;
    label.hidden = autoplay;
    preview.dataset.imageState = autoplay ? "loading" : "paused";
    if (autoplay) loadAttachmentImage(image);
    else image.removeAttribute("src");
  }
}
