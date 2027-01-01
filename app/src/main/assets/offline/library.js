// The Library: the login, the playlists and the saved songs.
const byId = (id) => document.getElementById(id);
const SAVED = "saved";

let library = { playlists: [], saved: [] };
let savedIds = new Set();
let queue = { waiting: [], current: "", percent: 0, finished: 0, error: "" };
let connected = true;

/** The open playlist: `{ id, name, coverArt, tracks }`. Its tracks are null until they load. */
let open = null;

// Helpers

let toastTimer;
function toast(text) {
  byId("toast").textContent = text;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { byId("toast").textContent = ""; }, 5000);
}

// Shows problems instead of hiding them.
const run = (name, args) => invoke(name, args).catch((error) => { toast(error.message); });

const songs = (count) => `${count} ${count === 1 ? "song" : "songs"}`;

function time(seconds) {
  const minutes = Math.round(seconds / 60);
  return minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
}

function size(bytes) {
  const megabytes = bytes / 1024 / 1024;
  return megabytes < 1000 ? `${Math.round(megabytes)} MB` : `${(megabytes / 1024).toFixed(1)} GB`;
}

function setCover(image, id) {
  const address = id ? `cover/${encodeURIComponent(id)}` : "";
  if (image.dataset.address === address) return;
  image.dataset.address = address;
  image.onerror = () => {
    image.removeAttribute("src");
    // Tries again next time.
    if (address) delete image.dataset.address;
  };
  if (address) image.src = address;
  else image.dispatchEvent(new Event("error"));
}

/** A dark color that fits the cover. Null for covers without color. */
function colorOf(image) {
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = 24;
  const context = canvas.getContext("2d", { willReadFrequently: true });
  context.drawImage(image, 0, 0, 24, 24);
  const { data } = context.getImageData(0, 0, 24, 24);
  let red = 0, green = 0, blue = 0, total = 0;
  for (let i = 0; i < data.length; i += 4) {
    const [r, g, b] = data.subarray(i, i + 3);
    // Strong colors count more.
    const weight = (Math.max(r, g, b) - Math.min(r, g, b)) ** 2;
    red += r * weight;
    green += g * weight;
    blue += b * weight;
    total += weight;
  }
  if (total < 24 * 24 * 100) return null;
  // White text must stay easy to read on it.
  const scale = 105 / Math.max(red, green, blue);
  return `rgb(${[red, green, blue].map((part) => Math.round(part * scale)).join(" ")})`;
}

/** Colors `element` like its cover. */
function tintWith(image, element) {
  const tint = (color) => element.style.setProperty("--tint", color ?? "#1c1c24");
  image.addEventListener("load", () => tint(colorOf(image)));
  image.addEventListener("error", () => tint(null));
}

/** Asks with the button's own text first, and only runs on the second tap. */
function askFirst(button, question, action) {
  let timer;
  let text;
  const label = button.querySelector("span") ?? button;
  const reset = () => {
    clearTimeout(timer);
    button.classList.remove("asking");
    label.textContent = text;
  };
  return () => {
    if (button.classList.contains("asking")) {
      reset();
      return action();
    }
    text = label.textContent;
    label.textContent = question;
    button.classList.add("asking");
    timer = setTimeout(reset, 4000);
  };
}

function showInsets(insets) {
  for (const [side, pixels] of Object.entries(insets)) {
    document.documentElement.style.setProperty(`--${side}`, `${pixels}px`);
  }
}

// Screens

function show(name) {
  for (const screen of ["login", "home", "playlist"]) byId(screen).hidden = screen !== name;
  byId("back").hidden = name !== "playlist";
  byId("open-account").hidden = byId("refresh").hidden = !library.server;
  showSavedButton();
}

/** Only on the first screen or the login, and only when there is something in it. */
function showSavedButton() {
  byId("play-kept").hidden = !savedIds.size;
  byId("open-saved").hidden = byId("home").hidden || !savedIds.size;
}

async function loadLibrary() {
  const newest = await run("library");
  if (!newest) return;
  library = newest;
  savedIds = new Set(library.saved);
  if (!library.server) {
    // Songs that were kept still play.
    if (open?.id !== SAVED) closePlaylist();
    return showStates();
  }
  if (byId("home").hidden && !open) show("home");
  showHome();
  showStates();
}

/** Shows the saved library first, and then the newest one. Returns whether the server answered. */
async function refresh() {
  await loadLibrary();
  if (!library.server) return;
  const reached = await run("refresh");
  if (reached !== undefined) setConnected(reached);
  await loadLibrary();
  return reached;
}

byId("refresh").addEventListener("click", async () => {
  byId("refresh").disabled = true;
  resetSongs();
  let reached = await refresh();
  watchEnd();
  if (reached && open) reached = await refreshTracks(open);
  byId("refresh").disabled = false;
  // Other problems already show their own message.
  if (reached !== undefined) toast(reached ? "Up to date" : "Could not reach the server");
});

function setConnected(reached) {
  connected = reached;
  byId("no-connection").hidden = connected;
  if (connected) songsReconnected();
  showHome();
  showStates();
}

function showHome() {
  showSavedButton();
  byId("no-playlists").hidden = library.playlists.length > 0 || !connected;

  const cards = byId("playlists");
  library.playlists.forEach((playlist, index) => {
    let card = cards.children[index];
    if (!card) {
      cards.append(byId("playlist-card").content.cloneNode(true));
      card = cards.children[index];
      card.addEventListener("click", () => openPlaylist(library.playlists[index]));
    }
    const { name, coverArt, songCount } = playlist;
    card.querySelector("b").textContent = name;
    card.querySelector(".dim span").textContent = songs(songCount);
    setCover(card.querySelector("img"), coverArt);
    card.classList.toggle("pinned", playlist.pinned);
    card.classList.toggle("complete", songCount > 0 && playlist.saved >= songCount);
    card.classList.toggle("unavailable", !connected && !playlist.saved);
  });
  while (cards.children.length > library.playlists.length) cards.lastElementChild.remove();
}

/** How big the playlists are. Remembered on the phone. */
function setView(view) {
  localStorage.setItem("view", view);
  byId("playlists").dataset.view = view;
  for (const button of byId("views").children) button.ariaPressed = button.dataset.view === view;
}
for (const button of byId("views").children) {
  button.addEventListener("click", () => setView(button.dataset.view));
}
setView(localStorage.getItem("view") ?? "large");

for (const id of ["open-saved", "play-kept"]) {
  byId(id).addEventListener("click", () => openPlaylist({ id: SAVED, name: "Saved songs" }));
}
byId("try-again").addEventListener("click", refresh);
byId("go-online").addEventListener("click", () => run("go_online"));

// One playlist

async function openPlaylist({ id, name, coverArt }) {
  const playlist = { id, name, coverArt, tracks: null };
  open = playlist;
  byId("playlist-name").textContent = name;
  setCover(byId("playlist-cover"), coverArt);
  byId("songs").replaceChildren();
  show("playlist");
  scrollTo(0, 0);

  await loadTracks(playlist);
  if (id !== SAVED) await refreshTracks(playlist);
}

async function refreshTracks(playlist) {
  const reached = await run("refresh_playlist", { id: playlist.id });
  if (reached !== undefined) setConnected(reached);
  await loadTracks(playlist);
  return reached;
}

async function loadTracks(playlist) {
  const tracks = await run("tracks", { id: playlist.id });
  // Another playlist can be open by now.
  if (open !== playlist) return;
  const changed = JSON.stringify(tracks) !== JSON.stringify(playlist.tracks);
  playlist.tracks = tracks ?? null;
  if (changed) showSongs();
  showStates();
}

function showSongs() {
  const tracks = open.tracks ?? [];
  // The list of saved songs has no cover of its own.
  if (!open.coverArt) setCover(byId("playlist-cover"), tracks[0]?.coverArt);
  byId("songs").replaceChildren(...tracks.map((track, index) => songRow(track, () => play(index))));
}

function songRow(track, onPlay) {
  const row = byId("song-row").content.cloneNode(true).firstElementChild;
  row.dataset.id = track.id;
  row.querySelector("b").textContent = track.title;
  row.querySelector(".dim").textContent = track.artist;
  setCover(row.querySelector("img"), track.coverArt);
  row.querySelector(".play-song").addEventListener("click", onPlay);
  const saved = row.querySelector(".saved");
  saved.addEventListener("click", askFirst(saved, "Remove?", () => removeSaved([track.id])));
  return row;
}

/** Updates which songs are saved, and which one plays. */
function showStates() {
  for (const row of document.querySelectorAll(".song")) {
    const { id } = row.dataset;
    const saved = savedIds.has(id);
    row.querySelector(".saved").hidden = !saved;
    row.classList.toggle("unavailable", !connected && !saved);
    row.classList.toggle("current", id === playing.id);
  }
  if (!open) return;

  const waitingIds = new Set(queue.waiting);
  byId("pin").hidden = open.id === SAVED;
  byId("pin").ariaPressed = isPinned(open.id);

  const tracks = open.tracks ?? [];
  const done = tracks.filter(({ id }) => savedIds.has(id)).length;
  const left = tracks.filter(({ id }) => waitingIds.has(id)).length;
  const total = tracks.reduce((sum, { duration }) => sum + duration, 0);
  const info = left ? `Saving, ${left} left` : `${songs(tracks.length)}, ${time(total)}`;
  byId("playlist-info").textContent = open.tracks ? info : "";
  byId("playlist-message").textContent = playlistMessage();
  byId("play-all").disabled = byId("shuffle-all").disabled = !playable().length;

  const button = byId("save-all");
  button.disabled = !tracks.length || (!connected && done < tracks.length && !left);
  const state = left ? "waiting" : tracks.length && done === tracks.length ? "done" : "none";
  button.dataset.state = state;
  button.querySelector("use").setAttribute("href", state === "done" ? "#i-cloud-done" : "#i-cloud");
  button.ariaLabel = {
    waiting: "Stop saving",
    done: "Remove the saved songs",
    none: "Save these songs",
  }[state];
  const part = trackIds().includes(queue.current) ? queue.percent : 0;
  button.style.setProperty("--percent", `${((tracks.length - left) * 100 + part) / tracks.length}%`);
}

function playlistMessage() {
  if (!open.tracks) return connected ? "Loading songs" : "Connect to your server once to see these songs.";
  if (open.tracks.length) return "";
  return open.id === SAVED ? "Nothing is saved yet." : "This playlist has no songs yet.";
}

const isPinned = (id) => library.playlists.some((playlist) => playlist.id === id && playlist.pinned);
byId("pin").addEventListener("click", async () => {
  const pinned = !isPinned(open.id);
  await run("set_pinned", { id: open.id, pinned });
  await loadLibrary();
  toast(pinned ? "Pinned to the top" : "Unpinned");
});

const trackIds = () => (open.tracks ?? []).map(({ id }) => id);

/** Without a connection, only saved songs play. */
const playable = (tracks = open.tracks ?? []) => tracks.filter(({ id }) => connected || savedIds.has(id));

const play = (index, shuffle) => playFrom(open.tracks, index, shuffle);

function playFrom(list, index, shuffle = false) {
  const tracks = playable(list);
  const start = tracks.indexOf(list[index]);
  if (start < 0) return toast("This song is not saved");
  run("play_songs", { ids: tracks.map(({ id }) => id), start, shuffle });
}

const firstPlayable = () => open.tracks.indexOf(playable()[0]);
byId("play-all").addEventListener("click", () => play(firstPlayable()));
byId("shuffle-all").addEventListener("click", () => play(firstPlayable(), true));

const removeAllHere = askFirst(byId("save-all"), "Remove?", async () => {
  await run("remove_playlist", { id: open.id });
  await afterRemoving();
});
byId("save-all").addEventListener("click", () => {
  const { state } = byId("save-all").dataset;
  if (state === "done") removeAllHere();
  else if (state === "waiting") run("cancel_saving", { ids: trackIds() });
  else run("save", { ids: trackIds() });
});

async function removeSaved(ids) {
  await run("remove_saved", { ids });
  await afterRemoving();
}

async function afterRemoving() {
  await loadLibrary();
  if (open?.id === SAVED) await loadTracks(open);
}

/** The app calls this when something about the saved songs changed. */
function showQueue(newest) {
  const before = queue;
  queue = newest;
  if (newest.error) toast(newest.error);
  if (newest.finished !== before.finished) loadLibrary();
  else showStates();
}

// Login and account

function showPassword(visible) {
  byId("password").type = visible ? "text" : "password";
  byId("show-password").ariaPressed = visible;
}
byId("show-password").addEventListener("click", () => showPassword(byId("password").type === "password"));

byId("login-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  showPassword(false);
  const button = byId("log-in");
  button.disabled = true;
  button.textContent = "Connecting";
  byId("login-error").textContent = "";
  try {
    await invoke("log_in", {
      server: byId("server").value,
      username: byId("username").value,
      password: byId("password").value,
    });
    byId("password").value = "";
    document.activeElement?.blur();
    await refresh();
    watchEnd();
  } catch (error) {
    byId("login-error").textContent = error.message;
  }
  button.disabled = false;
  button.textContent = "Log in";
});

byId("open-account").addEventListener("click", () => {
  byId("account-name").textContent = library.username;
  byId("avatar").textContent = [...library.username][0]?.toUpperCase() ?? "";
  byId("account-server").textContent = library.server.replace("https://", "");
  byId("account-space").textContent = savedIds.size ? `${songs(savedIds.size)}, ${size(library.size)}` : "None yet";
  byId("remove-all").hidden = !savedIds.size;
  savePlayed.checked = library.savePlayed;
  byId("account").showModal();
});
const savePlayed = document.querySelector("#save-played input");
savePlayed.addEventListener("change", async () => {
  await run("set_save_played", { on: savePlayed.checked });
  await loadLibrary();
});
byId("close-account").addEventListener("click", () => byId("account").close());
for (const dialog of document.querySelectorAll("dialog")) {
  dialog.addEventListener("click", ({ target }) => {
    // A tap next to it.
    if (target === dialog) dialog.close();
  });
}
byId("remove-all").addEventListener("click", askFirst(byId("remove-all"), "Remove them all?", async () => {
  byId("account").close();
  await run("remove_playlist", { id: SAVED });
  await afterRemoving();
}));
async function logOut(keepSongs) {
  byId("account").close();
  byId("ask-keep").close();
  await run("log_out", { keepSongs });
  open = null;
  byId("search").value = "";
  resetSongs();
  showTab("playlists-tab");
  await loadLibrary();
}
const logOutWithoutSongs = askFirst(byId("log-out"), "Log out?", () => logOut(false));
byId("log-out").addEventListener("click", () => {
  if (!savedIds.size) return logOutWithoutSongs();
  byId("account").close();
  byId("ask-keep").showModal();
});
byId("keep-songs").addEventListener("click", () => logOut(true));
byId("delete-songs").addEventListener("click", () => logOut(false));
byId("stay").addEventListener("click", () => byId("ask-keep").close());

// Moving around

addEventListener("scroll", () => {
  document.querySelector("header").classList.toggle("scrolled", scrollY > 8);
}, { passive: true });

function closePlaylist() {
  open = null;
  show(library.server ? "home" : "login");
  scrollTo(0, 0);
}
byId("back").addEventListener("click", closePlaylist);

/** The phone's back button. False when there is nothing to close. */
function goBack() {
  const dialog = document.querySelector("dialog[open]");
  if (dialog) dialog.close();
  else if (byId("player").classList.contains("open")) closePlayer();
  else if (open) closePlaylist();
  else if (library.server && byId("search").value) clearSearch();
  else return false;
  return true;
}
