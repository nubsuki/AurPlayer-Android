// The About tab: the version, release notes and updates. Uses the helpers from `main.js`.
invoke("get_version").then((version) => { byId("app-version").textContent = `Version ${version}`; });
for (const id of ["open-github", "more-info"]) {
  byId(id).addEventListener("click", () => invoke("open_github"));
}
byId("open-update").addEventListener("click", () => invoke("open_update"));

// Without internet, the page only shows the version.
invoke("check_releases").then(({ current, update }) => {
  showNotes(update ?? current);
  if (!update) return;
  byId("update-status").textContent = `Version ${update.version} is available.`;
  byId("open-update").hidden = false;
  byId("update-mark").hidden = false;
}).catch(() => {});

function showNotes(release) {
  const elements = release ? readNotes(release.notes) : [];
  byId("release-notes").hidden = elements.length === 0;
  if (elements.length === 0) return;
  const title = document.createElement("h4");
  title.textContent = `What's new in ${release.version}`;
  byId("release-notes").replaceChildren(title, ...elements);
}

// Turns GitHub's text into headings, lists, tables and paragraphs. Leaves out pictures.
function readNotes(notes) {
  const elements = [];
  let heading = null;
  const add = (tag, text) => {
    const element = document.createElement(tag);
    // Every second part was between ** and **.
    element.append(...text.split("**").map((part, index) => {
      if (index % 2 === 0) return part;
      const bold = document.createElement("strong");
      bold.textContent = part;
      return bold;
    }));
    return element;
  };

  for (const line of notes.split("\n")) {
    const text = line
      .replace(/<[^>]*>|!\[.*?\]\(.*?\)/g, "")
      .replace(/\[(.*?)\]\(.*?\)/g, "$1")
      .trim();
    if (!text || text.startsWith("**Full Changelog**")) continue;

    const [, hashes, title] = text.match(/^(#+)\s+(.*)/) ?? [];
    if (hashes) {
      heading = add("h5", title);
      continue;
    }
    // Only shows headings that have something below them.
    if (heading) elements.push(heading);
    heading = null;

    if (text.startsWith("|")) {
      // The line below the header, such as |---|---|.
      if (/^[|:\s-]+$/.test(text)) continue;
      const isHeader = elements.at(-1)?.tagName !== "TABLE";
      if (isHeader) elements.push(document.createElement("table"));
      const row = document.createElement("tr");
      const cells = text.replace(/^\||\|$/g, "").split("|");
      row.append(...cells.map((cell) => add(isHeader ? "th" : "td", cell.trim())));
      elements.at(-1).append(row);
      continue;
    }

    const [, item] = text.match(/^[-*]\s+(.*)/) ?? [];
    if (!item) {
      elements.push(add("p", text));
      continue;
    }
    if (elements.at(-1)?.tagName !== "UL") elements.push(document.createElement("ul"));
    elements.at(-1).append(add("li", item));
  }
  return elements;
}
