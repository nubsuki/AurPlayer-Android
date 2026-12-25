// Adds the settings button to YouTube Music's top bar.
(() => {
  if (window !== top) return;
  const SVG = "http://www.w3.org/2000/svg";
  const path = document.createElementNS(SVG, "path");
  path.setAttribute("d", "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z");
  const icon = document.createElementNS(SVG, "svg");
  icon.setAttribute("viewBox", "0 0 24 24");
  icon.style.cssText = "display: block; width: 24px; height: 24px; margin: auto; fill: #fff;";
  icon.append(path);

  const button = document.createElement("button");
  button.ariaLabel = "AurPlayer settings";
  button.style.cssText = "flex: none; width: 40px; height: 48px; margin-right: 4px; padding: 0; border: 0; background: none;";
  button.append(icon);
  button.addEventListener("click", () => aurplayerGear.postMessage("open"));

  let seen = false;
  let placed = false;

  const place = () => {
    const bar = document.querySelector("ytmusic-nav-bar #right-content");
    if (bar && !bar.contains(button)) bar.prepend(button);

    // The bar can hide for a while, so being seen once is enough.
    const { width, right } = button.getBoundingClientRect();
    seen ||= width > 0 && right <= innerWidth;
    if (placed === (seen && button.isConnected)) return;
    placed = !placed;
    // The app shows its own gear when this one is missing.
    aurplayerGear.postMessage(placed ? "placed" : "missing");
  };
  setInterval(place, 500);
})();
