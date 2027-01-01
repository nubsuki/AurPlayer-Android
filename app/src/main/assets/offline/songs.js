// The Library: the list of all songs, and the search.

/** The songs that are loaded so far. `complete` means that there are no more. */
let songList;

function resetSongs() {
  songList = { query: byId("search").value.trim(), tracks: [], loading: false, complete: false, reached: true };
  byId("all-songs").replaceChildren();
  showSongsMessage();
}

/** Loads the next part of the list. */
async function loadMore() {
  const list = songList;
  if (list.loading || list.complete) return;
  list.loading = true;
  showSongsMessage();
  const answer = await run("songs", { query: list.query, offset: list.tracks.length });
  // Another search can be open by now.
  if (songList !== list) return;
  list.loading = false;
  // Without a connection, the saved songs only fill an empty list.
  const useful = answer && (answer.reached || !list.tracks.length);
  if (useful) {
    addSongs(answer.songs);
    list.reached = answer.reached;
    list.complete = !answer.reached || !answer.songs.length;
  }
  showSongsMessage();
  if (answer && answer.reached !== connected) setConnected(answer.reached);
  else showStates();
  // Does not try again at once after a problem.
  if (useful) watchEnd();
}

function addSongs(tracks) {
  const first = songList.tracks.length;
  const list = songList.tracks;
  list.push(...tracks);
  byId("all-songs").append(...tracks.map((track, i) => songRow(track, () => playFrom(list, first + i))));
}

function showSongsMessage() {
  const { query, tracks, loading, complete, reached } = songList;
  let text = "";
  if (loading) text = "Loading songs";
  else if (complete && !tracks.length) {
    if (query) text = reached ? "No songs found." : "No saved songs found.";
    else text = reached ? "Your server has no songs yet." : "Nothing is saved yet.";
  }
  byId("songs-message").textContent = text;
}

/** Goes on after the connection came back. */
function songsReconnected() {
  if (!songList.reached) resetSongs();
  watchEnd();
}

// Loads more before the end of the list is on the screen.
const endWatcher = new IntersectionObserver(([end]) => {
  if (end.isIntersecting) loadMore();
}, { rootMargin: "1000px" });

/** Watching again also checks a list that is still too short. */
function watchEnd() {
  endWatcher.unobserve(byId("songs-end"));
  endWatcher.observe(byId("songs-end"));
}

let searchTimer;
function search() {
  clearTimeout(searchTimer);
  if (byId("search").value.trim() === songList.query) return;
  resetSongs();
  scrollTo(0, 0);
  watchEnd();
}
byId("search").addEventListener("input", () => {
  clearTimeout(searchTimer);
  // Waits until the user stops typing.
  searchTimer = setTimeout(search, 300);
});
byId("search-form").addEventListener("submit", (event) => {
  event.preventDefault();
  byId("search").blur();
  search();
});

function clearSearch() {
  byId("search").value = "";
  search();
}

function showTab(name) {
  for (const button of byId("tabs").children) {
    button.ariaPressed = button.dataset.tab === name;
    byId(button.dataset.tab).hidden = button.dataset.tab !== name;
  }
  byId("views").hidden = name !== "playlists-tab";
  scrollTo(0, 0);
}
for (const button of byId("tabs").children) {
  button.addEventListener("click", () => showTab(button.dataset.tab));
}

resetSongs();
showTab("playlists-tab");
watchEnd();
