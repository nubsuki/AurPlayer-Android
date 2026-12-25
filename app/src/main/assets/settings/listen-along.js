// The Listen Along tab. Uses the helpers from `main.js`.
const PARTY_REFRESH = 3000;
// Same as on Windows, so the pictures match.
const AVATAR_URL = "https://api.dicebear.com/10.x/constellation/svg?backgroundColor=1c1c1f&constellationColor=f0f0f2&seed=";

let partyStatus = { username: "", connecting: false, message: "" };
let openParties = [];

byId("show-listen-along").addEventListener("click", loadParties);

// Returns whether it worked.
async function tryParty(command, args) {
  let failure = "";
  try {
    await invoke(command, args);
  } catch (error) {
    failure = error.message;
  }
  byId("party-error").textContent = failure;
  await loadStatus();
  return !failure;
}

function createAvatar(name) {
  const avatar = document.createElement("span");
  avatar.className = "avatar";
  // Shows the first letter if the picture does not load.
  avatar.textContent = name.charAt(0).toUpperCase();
  const image = new Image();
  image.alt = "";
  image.addEventListener("error", () => image.remove());
  image.src = AVATAR_URL + encodeURIComponent(name);
  avatar.append(image);
  return avatar;
}

function memberChip(name) {
  const chip = document.createElement("span");
  chip.className = "member";
  chip.append(createAvatar(name), name);
  return chip;
}

// Name
const nameInput = byId("username");
const nameChanged = () => nameInput.value.trim() !== partyStatus.username;
nameInput.addEventListener("input", () => { byId("save-name").hidden = !nameChanged(); });

byId("name-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!nameChanged() || await tryParty("set_username", { name: nameInput.value })) nameInput.blur();
});

// Status
let shownStatus;

async function loadStatus() {
  const status = await invoke("party_status");
  if (JSON.stringify(status) === shownStatus) return;
  const first = shownStatus === undefined;
  shownStatus = JSON.stringify(status);
  const oldName = partyStatus.username;
  partyStatus = status;
  const { username, connecting, party, message } = status;

  if (first || username !== oldName) nameInput.value = username;
  nameInput.disabled = connecting || party !== undefined;
  byId("save-name").hidden = !nameChanged();

  byId("party").hidden = !party && !connecting;
  byId("party-title").textContent = !party ? "Connecting…"
    : party.hosting ? `Your party: ${party.code}` : `Listening with ${party.hostName}`;
  byId("party-help").textContent = !party ? ""
    : party.hosting ? "Everyone hears what you play. Friends can join with the code or from the list of parties."
      : "Only the host can play, pause or skip.";
  byId("leave-party").textContent = party?.hosting ? "End party" : "Leave";
  byId("host-party").hidden = party !== undefined || connecting;
  byId("host-party").disabled = !username;
  byId("party-members").replaceChildren(...(party?.members ?? []).map(memberChip));
  byId("party-message").textContent = message;
  showOpenParties();
  if (first && party) byId("show-listen-along").click();
}

byId("leave-party").addEventListener("click", () => tryParty("leave_party"));

byId("host-party").addEventListener("click", async ({ target }) => {
  target.disabled = true;
  await tryParty("host_party");
  target.disabled = !partyStatus.username;
});

// Open parties
function partyCard({ id, hostName, memberCount, state }) {
  const card = byId("party-card").content.cloneNode(true);
  const find = (selector) => card.querySelector(selector);
  const { song, artist, thumbnail, isPlaying } = state;

  find(".party-host").append(createAvatar(hostName), hostName);
  find(".party-song").textContent = song || "No song yet";
  find(".party-artist").textContent = [
    artist,
    song && !isPlaying && "Paused",
    `${memberCount} ${memberCount === 1 ? "listener" : "listeners"}`,
  ].filter(Boolean).join(" · ");
  if (thumbnail) find(".cover").src = thumbnail;

  const button = find("button");
  button.disabled = !partyStatus.username || partyStatus.connecting;
  button.ariaLabel = `Join ${hostName}`;
  button.addEventListener("click", async () => {
    button.disabled = true;
    await tryParty("join_party", { code: id });
    button.disabled = false;
  });
  return card;
}

let shownParties;

function showOpenParties() {
  const search = byId("party-search").value.trim().toLowerCase();
  const { username, connecting, party } = partyStatus;
  const matches = openParties.filter(({ id, hostName }) => id !== party?.code &&
    (hostName.toLowerCase().includes(search) || id.toLowerCase().includes(search)));

  // Redrawing for nothing could lose a tap.
  const next = JSON.stringify([matches, username, connecting, search]);
  if (next === shownParties) return;
  shownParties = next;

  byId("party-list").replaceChildren(...matches.map(partyCard));
  if (matches.length === 0) {
    const empty = document.createElement("p");
    empty.className = "empty";
    empty.textContent = search ? "No party matches your search." : "No other parties right now.";
    byId("party-list").append(empty);
  }
}
byId("party-search").addEventListener("input", showOpenParties);

let partyTimer;

async function loadParties() {
  clearTimeout(partyTimer);
  if (byId("listen-along").hidden) return;
  try {
    openParties = await invoke("list_parties");
    byId("server-error").textContent = "";
  } catch (error) {
    openParties = [];
    byId("server-error").textContent = error.message;
  }
  showOpenParties();
  clearTimeout(partyTimer);
  partyTimer = setTimeout(loadParties, PARTY_REFRESH);
}

loadStatus();
setInterval(loadStatus, 1000);
