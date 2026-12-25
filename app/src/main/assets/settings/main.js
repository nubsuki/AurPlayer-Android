// The settings page: the tabs and the plugins.
const PANELS_ORIGIN = "https://plugins.aurplayer.invalid";
const MAX_PANEL_HEIGHT = 400;

// What panels can ask the app for.
const PANEL_COMMANDS = {
  load_settings: "load_plugin_settings",
  save_settings: "save_plugin_settings",
  load_shared: "load_plugin_shared",
  tell: "tell_plugin",
};

const byId = (id) => document.getElementById(id);

// Runs a command in the app, see `runCommand` in `MainActivity.kt`.
const waiting = new Map();
let lastId = 0;

function invoke(name, args = {}) {
  return new Promise((resolve, reject) => {
    waiting.set(++lastId, { resolve, reject });
    aurplayerApp.postMessage(JSON.stringify({ id: lastId, name, args }));
  });
}

aurplayerApp.onmessage = ({ data }) => {
  const { id, result, error } = JSON.parse(data);
  const { resolve, reject } = waiting.get(id);
  waiting.delete(id);
  if (error === undefined) resolve(result);
  else reject(new Error(error));
};

const TABS = ["plugins", "listen-along", "about"];
for (const name of TABS) {
  byId(`show-${name}`).addEventListener("click", () => {
    for (const tab of TABS) {
      byId(tab).hidden = tab !== name;
      byId(`show-${tab}`).ariaPressed = tab === name;
    }
    scrollTo(0, 0);
  });
}

const pluginFile = (id, name) =>
  `${PANELS_ORIGIN}/${encodeURIComponent(id)}/${encodeURIComponent(name)}`;

// Cards that are open, so they stay open when the list reloads.
const opened = new Set();

function pluginCard(plugin) {
  const card = byId("plugin-card").content.cloneNode(true);
  const find = (selector) => card.querySelector(selector);

  find(".name").textContent = plugin.name;
  find(".version").textContent = plugin.version;
  find(".description").textContent = plugin.description ?? "";
  find(".error").textContent = plugin.error ?? "";
  find(".status").dataset.plugin = plugin.id;

  if (plugin.icon) {
    const image = document.createElement("img");
    image.alt = "";
    image.src = pluginFile(plugin.id, plugin.icon);
    find(".icon").append(image);
  } else {
    find(".icon").textContent = plugin.name.charAt(0).toUpperCase();
  }

  const open = find(".open");
  open.disabled = plugin.error !== undefined;
  const more = find(".more");
  const show = (visible) => {
    more.hidden = !visible;
    open.ariaExpanded = visible;
  };
  show(opened.has(plugin.id));
  open.addEventListener("click", () => {
    if (more.hidden) opened.add(plugin.id);
    else opened.delete(plugin.id);
    show(more.hidden);
  });

  for (const { label, value } of plugin.details ?? []) {
    const term = document.createElement("dt");
    const description = document.createElement("dd");
    term.textContent = label;
    description.textContent = value;
    find(".details").append(term, description);
  }

  const panel = find(".panel");
  if (plugin.panel) {
    panel.title = plugin.name;
    panel.dataset.plugin = plugin.id;
    panel.src = pluginFile(plugin.id, plugin.panel);
  } else {
    panel.remove();
  }

  const toggle = find(".switch");
  toggle.ariaLabel = plugin.name;
  toggle.checked = plugin.enabled;
  toggle.disabled = plugin.error !== undefined && !plugin.enabled;
  toggle.addEventListener("change", () =>
    change("set_plugin_enabled", { id: plugin.id, enabled: toggle.checked }));

  // The first tap asks, the second one deletes.
  const uninstall = find(".uninstall");
  const icon = find(".uninstall svg");
  const question = find(".uninstall span");
  const ask = (sure) => {
    icon.style.display = sure ? "none" : "";
    question.hidden = !sure;
    uninstall.ariaLabel = sure ? `Tap again to uninstall ${plugin.name}` : `Uninstall ${plugin.name}`;
  };
  ask(false);
  uninstall.addEventListener("click", () => {
    if (!question.hidden) {
      change("uninstall_plugin", { id: plugin.id });
      return;
    }
    ask(true);
    setTimeout(() => ask(false), 3000);
  });
  return card;
}

let shownPlugins;

// Keeps the cards if nothing changed, because a panel may be busy.
async function loadPlugins() {
  const plugins = await invoke("list_plugins");
  if (JSON.stringify(plugins) === shownPlugins) return;
  shownPlugins = JSON.stringify(plugins);
  byId("plugin-list").replaceChildren(...plugins.map(pluginCard));
  if (plugins.length === 0) {
    const empty = document.createElement("p");
    empty.className = "empty";
    empty.textContent = "No plugins yet.";
    byId("plugin-list").append(empty);
  }
}

// Returns the error, if any.
async function change(command, args) {
  if (byId("plugins").inert) return "Another change is still running.";
  byId("plugins").inert = true;
  let failure = "";
  try {
    await invoke(command, args);
  } catch (error) {
    failure = error.message;
    shownPlugins = undefined; // Puts the switches back.
  }
  byId("error").textContent = failure;
  await loadPlugins();
  byId("plugins").inert = false;
  return failure;
}

// Plugins can show a short text on their card.
async function updateStatuses() {
  const statuses = await invoke("plugin_statuses");
  for (const element of document.querySelectorAll(".status")) {
    element.textContent = statuses[element.dataset.plugin] ?? "";
  }
}

// Messages from panels, sent by `panel-api.js`.
window.addEventListener("message", async ({ source, data }) => {
  const panels = [...document.querySelectorAll(".panel")];
  const panel = panels.find((frame) => frame.contentWindow === source);
  if (!panel) return;

  if (data.type === "resize") {
    panel.style.height = `${Math.min(data.height, MAX_PANEL_HEIGHT)}px`;
  } else if (data.type === "update") {
    const { script, details } = data;
    const error = await change("update_plugin", { id: panel.dataset.plugin, script, details });
    source?.postMessage({ id: data.id, error }, "*");
  } else if (data.type in PANEL_COMMANDS) {
    const answer = { id: data.id };
    try {
      const { settings, message } = data;
      const args = { id: panel.dataset.plugin, settings, message };
      answer.result = await invoke(PANEL_COMMANDS[data.type], args);
    } catch (error) {
      answer.error = error.message;
    }
    source?.postMessage(answer, "*");
  }
});

byId("install").addEventListener("click", () => change("install_plugin"));
byId("error").addEventListener("click", () => { byId("error").textContent = ""; });
byId("close").addEventListener("click", () => invoke("close"));
loadPlugins();
updateStatuses();
setInterval(updateStatuses, 1000);
