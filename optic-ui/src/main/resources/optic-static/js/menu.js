/* Runs before the page is painted: applies the remembered state of the menu. */
(function () {
  "use strict";

  var root = document.documentElement;
  var saved = null;
  root.classList.add("js");
  try {
    saved = localStorage.getItem("optic-menu");
  } catch (e) {
    // Storage can be blocked; the menu then starts in its default state.
  }
  if (saved ? saved === "closed" : window.matchMedia("(max-width: 800px)").matches) {
    root.classList.add("menu-closed");
  }
})();
