// Removes the blue box that Android shows on everything you tap.
(() => {
  const style = new CSSStyleSheet();
  style.replaceSync("html { -webkit-tap-highlight-color: transparent; }");
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, style];
})();
