// The Library: the small and the big player.
const all = (selector) => document.querySelectorAll(selector);

/** The song from the app, see `showPlayer` in `OfflineActivity.kt`. */
let playing = {};
let receivedAt = 0;
let seeking = false;

const clock = (ms) => {
  const seconds = Math.floor(ms / 1000);
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
};

/** The app calls this on every change. */
function showPlayer(state) {
  // The details can arrive after the id.
  const songChanged = ["id", "title", "cover"].some((name) => state[name] !== playing[name]);
  playing = state;
  receivedAt = performance.now();
  byId("bar").hidden = !state.id;
  document.body.classList.toggle("has-song", Boolean(state.id));
  if (!state.id) closePlayer();

  if (songChanged) {
    for (const title of all(".song-title")) title.textContent = state.title ?? "";
    for (const artist of all(".song-artist")) artist.textContent = state.artist ?? "";
    for (const image of all(":is(#bar, #player) img")) setCover(image, state.cover);
    showStates();
  }
  for (const button of all(".play-pause")) {
    button.querySelector("use").setAttribute("href", state.playing ? "#i-pause" : "#i-play");
    button.ariaLabel = state.playing ? "Pause" : "Play";
    button.classList.toggle("loading", Boolean(state.loading));
  }
  byId("shuffle").ariaPressed = Boolean(state.shuffle);
  byId("repeat").ariaPressed = state.repeat !== 0;
  // 1 repeats the song, and 2 the playlist.
  byId("repeat").querySelector("use").setAttribute("href", state.repeat === 1 ? "#i-repeat-one" : "#i-repeat");
  byId("repeat").ariaLabel = ["Repeat", "Repeat this song", "Repeat all"][state.repeat];
  showPosition();
}

function showProblem({ text }) {
  toast(text);
}

function showPosition() {
  if (!playing.id || seeking) return;
  const passed = playing.playing && !playing.loading ? performance.now() - receivedAt : 0;
  const position = Math.min(playing.position + passed, playing.duration);
  byId("seek").max = playing.duration;
  byId("seek").value = position;
  showTime(position);
}

function showTime(position) {
  const played = playing.duration ? position / playing.duration : 0;
  document.body.style.setProperty("--played", played);
  byId("position").textContent = clock(position);
  byId("duration").textContent = clock(playing.duration);
}

setInterval(() => {
  if (playing.playing && !document.hidden) showPosition();
}, 500);

byId("seek").addEventListener("input", ({ target }) => {
  seeking = true;
  showTime(Number(target.value));
});
byId("seek").addEventListener("change", ({ target }) => {
  seeking = false;
  run("seek", { position: Number(target.value) });
});

for (const button of all(".play-pause")) button.addEventListener("click", () => run("play_pause"));
for (const button of all(".next")) button.addEventListener("click", () => run("next"));
for (const name of ["previous", "shuffle", "repeat"]) {
  byId(name).addEventListener("click", () => run(name));
}

// Opening and closing

function setPlayerOpen(isOpen) {
  byId("player").classList.toggle("open", isOpen);
  byId("player").inert = !isOpen;
  byId("screen").inert = isOpen;
}
const closePlayer = () => setPlayerOpen(false);
byId("open-player").addEventListener("click", () => setPlayerOpen(true));
byId("close-player").addEventListener("click", closePlayer);

function closeOnSwipeDown(element, close) {
  let start = null;
  element.addEventListener("touchstart", ({ target, touches }) => {
    // A scrolled panel moves back up first.
    start = target === byId("seek") || element.scrollTop > 0 ? null : touches[0];
  }, { passive: true });
  element.addEventListener("touchend", ({ changedTouches: [end] }) => {
    if (!start) return;
    const down = end.clientY - start.clientY;
    if (down > 90 && down > 2 * Math.abs(end.clientX - start.clientX)) close();
  }, { passive: true });
}
closeOnSwipeDown(byId("player"), closePlayer);
for (const dialog of all("dialog")) closeOnSwipeDown(dialog, () => dialog.close());

tintWith(document.querySelector("#player img"), document.body);
tintWith(byId("playlist-cover"), byId("playlist"));

// Start

run("ready");
refresh();
document.addEventListener("visibilitychange", () => {
  if (!document.hidden && library.server) refresh();
});
addEventListener("online", refresh);
