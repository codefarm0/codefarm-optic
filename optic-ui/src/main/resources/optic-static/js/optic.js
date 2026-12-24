/* Codefarm Optic UI behaviour: charts (uPlot), pause/resume of live fragments, small helpers.
   No inline scripts are needed, so the UI works under a strict script-src CSP. */
(function () {
  "use strict";

  var AXIS = "#5B6478";
  var GRID = "#EEF1F7";

  function formatValue(value, unit) {
    if (value == null) {
      return "";
    }
    var rounded = Math.abs(value) >= 100 ? Math.round(value) : Math.round(value * 100) / 100;
    return rounded + (unit ? " " + unit : "");
  }

  function toUplotData(json) {
    var data = [json.timestamps];
    json.series.forEach(function (line) {
      data.push(line.values);
    });
    return data;
  }

  function countValues(values) {
    return values.filter(function (v) {
      return v != null;
    }).length;
  }

  function hasData(json) {
    return json.series.some(function (line) {
      return line.values.some(function (v) {
        return v != null && v !== 0;
      });
    });
  }

  function chartOptions(el, json) {
    var series = [{}];
    json.series.forEach(function (line, i) {
      series.push({
        label: line.label,
        stroke: line.color,
        width: i === 1 && json.series.length > 1 ? 2.5 : 2,
        // Markers only when a line has too few points to read as a line.
        points: { show: countValues(line.values) < 4, size: 6, fill: line.color },
        value: function (u, v) {
          return formatValue(v, json.unit);
        }
      });
    });
    return {
      width: Math.max(el.clientWidth, 200),
      height: Number(el.getAttribute("data-height") || 220),
      legend: { show: false },
      cursor: { drag: { x: false, y: false } },
      scales: { y: { range: function (u, min, max) { return [0, max > 0 ? max * 1.1 : 1]; } } },
      axes: [
        {
          stroke: AXIS,
          grid: { stroke: GRID, width: 1 },
          ticks: { show: false },
          space: 80,
          values: function (u, ticks) {
            return ticks.map(function (t) {
              return new Date(t * 1000).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
            });
          }
        },
        {
          stroke: AXIS,
          grid: { stroke: GRID, width: 1 },
          ticks: { show: false },
          size: 56,
          values: function (u, values) {
            return values.map(function (v) {
              return formatValue(v, json.unit);
            });
          }
        }
      ],
      series: series
    };
  }

  function renderChart(el) {
    var url = el.getAttribute("data-series-url");
    if (!url || typeof uPlot === "undefined") {
      return;
    }
    fetch(url, { headers: { Accept: "application/json" }, credentials: "same-origin" })
      .then(function (response) {
        if (!response.ok) {
          throw new Error("HTTP " + response.status);
        }
        return response.json();
      })
      .then(function (json) {
        var empty = el.querySelector(".chart-empty");
        if (empty) {
          empty.hidden = hasData(json);
        }
        if (el._uplot) {
          el._uplot.setData(toUplotData(json));
          return;
        }
        el._uplot = new uPlot(chartOptions(el, json), toUplotData(json), el);
        if (window.ResizeObserver) {
          new ResizeObserver(function () {
            if (el._uplot && el.clientWidth > 0) {
              el._uplot.setSize({ width: el.clientWidth, height: el._uplot.height });
            }
          }).observe(el);
        }
      })
      .catch(function () {
        var empty = el.querySelector(".chart-empty");
        if (empty) {
          empty.hidden = false;
          empty.textContent = "Chart data unavailable";
        }
      });
  }

  function initCharts(root) {
    root.querySelectorAll(".chart[data-series-url]").forEach(function (el) {
      if (el._opticInit) {
        return;
      }
      el._opticInit = true;
      renderChart(el);
      var seconds = Number(el.getAttribute("data-refresh") || 0);
      if (seconds > 0) {
        setInterval(function () {
          if (!document.hidden && !el.closest("[data-paused]")) {
            renderChart(el);
          }
        }, seconds * 1000);
      }
    });
  }

  function initPauseButtons(root) {
    root.querySelectorAll("[data-pause-target]").forEach(function (button) {
      if (button._opticInit) {
        return;
      }
      button._opticInit = true;
      button.addEventListener("click", function () {
        var target = document.getElementById(button.getAttribute("data-pause-target"));
        if (!target) {
          return;
        }
        var paused = target.hasAttribute("data-paused");
        if (paused) {
          target.removeAttribute("data-paused");
          document.body.classList.remove("paused");
        } else {
          target.setAttribute("data-paused", "");
          document.body.classList.add("paused");
        }
        button.setAttribute("aria-pressed", String(!paused));
        button.textContent = paused ? "Pause" : "Resume";
      });
    });
  }

  /* ---------- Flow view: a dot follows the request; the server renders the finished diagram and the moves ---------- */

  var INTERNAL_CALL_MS = 480;
  var INTERNAL_RETURN_MS = 240;
  var NETWORK_CALL_MS = 1000;
  var NETWORK_RETURN_MS = 600;
  var EDGE_MS = 600;
  // More than a scrollbar, which could otherwise come and go with every redraw.
  var MIN_FLOW_GROWTH = 20;
  var RESIZE_PAUSE_MS = 150;
  var playNextFlow = true;
  var selectedSpan = "";
  var servicesChosen = false;
  var requestedRoom = 0;

  function readHops(flow) {
    var items = Array.prototype.slice.call(flow.querySelectorAll(".flow-hops li"));
    return items.map(function (item, i) {
      var id = item.getAttribute("data-wire");
      var node = item.getAttribute("data-node");
      var back = item.getAttribute("data-back") === "true";
      var network = item.getAttribute("data-network") === "true";
      var last = i === items.length - 1;
      var ms = back ? INTERNAL_RETURN_MS : INTERNAL_CALL_MS;
      if (network) {
        ms = back ? NETWORK_RETURN_MS : NETWORK_CALL_MS;
      } else if (i === 0 || last) {
        ms = EDGE_MS;
      }
      return {
        wire: flow.querySelector('path[data-id="' + id + '"]'),
        label: flow.querySelector('[data-label="' + id + '"]'),
        target: last ? flow.querySelector('[data-id="end"]') : node && flow.querySelector('.node[data-id="' + node + '"], .svc[data-id="' + node + '"]'),
        back: back,
        network: network,
        failed: item.getAttribute("data-failed") === "true",
        caption: item.textContent,
        ms: ms
      };
    });
  }

  function initFlow(view) {
    var flow = view.querySelector(".flow");
    var stage = flow.parentElement;
    var replay = view.querySelector("[data-flow-replay]");
    var pause = view.querySelector("[data-flow-pause]");
    var caption = view.querySelector(".flow-caption");
    var dot = view.querySelector(".dot");
    var hops = readHops(flow);
    var width = Number(flow.getAttribute("data-width"));
    var height = Number(flow.getAttribute("data-height"));
    var frame = 0;
    var index = 0;
    var progress = 0;
    var previous = 0;

    function room() {
      return Math.floor(stage.clientWidth - 8);
    }

    /* The last resort for very small screens. */
    function shrink() {
      var scale = Math.min(1, room() / width);
      flow.style.transform = scale < 1 ? "scale(" + scale + ")" : "";
      stage.style.height = scale < 1 ? height * scale + 8 + "px" : "";
    }

    /* Whether the server should draw the diagram again for the width of the page. */
    function needsRedraw() {
      var drawnFor = Number(view.getAttribute("data-room"));
      // The server limits the width, so the diagram may be drawn for another one than requested.
      if (room() <= 0 || room() === drawnFor || room() === requestedRoom) {
        return false;
      }
      return room() < drawnFor
        ? width > room() || view.getAttribute("data-cramped") === "true"
        : view.getAttribute("data-cramped") === "true" && room() - drawnFor > MIN_FLOW_GROWTH;
    }

    function redraw(play) {
      playNextFlow = play;
      htmx.ajax("GET", view.getAttribute("data-fragment"), { source: view, target: view, swap: "outerHTML" });
    }

    function watchWidth() {
      var timer = 0;
      var last = stage.clientWidth;
      var observer = new ResizeObserver(function () {
        if (!document.body.contains(view)) {
          observer.disconnect();
          return;
        }
        if (stage.clientWidth === last || stage.clientWidth === 0) {
          return;
        }
        last = stage.clientWidth;
        shrink();
        clearTimeout(timer);
        timer = setTimeout(function () {
          if (document.body.contains(view) && needsRedraw()) {
            redraw(flow.classList.contains("playing"));
          }
        }, RESIZE_PAUSE_MS);
      });
      observer.observe(stage);
    }

    function highlight(element) {
      flow.querySelectorAll(".now").forEach(function (el) {
        el.classList.remove("now");
      });
      if (element) {
        element.classList.add("lit", "now");
      }
    }

    function stop() {
      cancelAnimationFrame(frame);
      frame = 0;
    }

    function finish() {
      stop();
      flow.classList.remove("playing");
      highlight(null);
      pause.hidden = true;
    }

    function begin() {
      stop();
      index = 0;
      progress = 0;
      previous = 0;
      flow.querySelectorAll(".lit").forEach(function (el) {
        el.classList.remove("lit");
      });
      highlight(null);
      flow.classList.add("playing");
      pause.hidden = false;
      pause.textContent = "Pause";
      frame = requestAnimationFrame(tick);
    }

    function enter(hop) {
      if (hop.caption) {
        caption.textContent = hop.caption;
      }
      hop.wire.classList.add("lit");
      if (hop.label) {
        hop.label.classList.add("lit");
      }
      dot.setAttribute("class", "dot" + (hop.failed ? " err" : hop.network ? " network" : ""));
    }

    function tick(time) {
      if (!document.body.contains(flow)) {
        return;
      }
      var hop = hops[index];
      if (progress === 0) {
        enter(hop);
      }
      // A step of at most 60 ms: a background tab must not jump ahead when it becomes visible again.
      progress = Math.min(1, progress + (previous ? Math.min(time - previous, 60) : 16) / hop.ms);
      previous = time;
      var eased = progress < 0.5 ? 2 * progress * progress : 1 - Math.pow(2 - 2 * progress, 2) / 2;
      var point = hop.wire.getPointAtLength(hop.wire.getTotalLength() * (hop.back ? 1 - eased : eased));
      dot.setAttribute("cx", point.x);
      dot.setAttribute("cy", point.y);
      if (progress === 1) {
        highlight(hop.target);
        index += 1;
        progress = 0;
        if (index === hops.length) {
          finish();
          return;
        }
      }
      frame = requestAnimationFrame(tick);
    }

    pause.addEventListener("click", function () {
      if (frame) {
        stop();
        pause.textContent = "Continue";
      } else {
        previous = 0;
        pause.textContent = "Pause";
        frame = requestAnimationFrame(tick);
      }
    });
    replay.addEventListener("click", begin);
    replay.hidden = false;
    caption.textContent = "Select a service, a line between services or a step for details.";
    watchWidth();
    if (playNextFlow && needsRedraw()) {
      view.classList.add("refitting");
      redraw(true);
      return;
    }
    shrink();
    if (playNextFlow && flow.offsetParent !== null && !window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      begin();
    }
    playNextFlow = false;
  }

  function initFlows(root) {
    root.querySelectorAll(".flow-view").forEach(function (view) {
      if (!view._opticInit) {
        view._opticInit = true;
        initFlow(view);
      }
    });
  }

  /* CSS chooses the view when the URL names none; assistive technology needs to hear which one it was. */
  function markDefaultView(root) {
    root.querySelectorAll(".segmented.auto").forEach(function (views) {
      var narrow = window.matchMedia("(max-width: 800px)").matches;
      views.querySelector(narrow ? ".narrow-default" : ".wide-default").setAttribute("aria-current", "true");
    });
  }

  /* ---------- Service map: drawn by the server for the width of the page ---------- */

  var MIN_MAP_CHANGE = 20;
  var requestedMapRoom = 0;
  var mapChosen = false;
  var revealSelection = false;
  var focusedPick = "";
  var unconnectedOpen = false;

  function mapRoom(page) {
    return Math.floor(page.querySelector(".map-room").clientWidth);
  }

  function redrawMap(page) {
    htmx.ajax("GET", page.getAttribute("data-fragment"), { source: page, target: page, swap: "outerHTML" });
  }

  /* The last resort for very small screens. */
  function shrinkMap(page) {
    var map = page.querySelector(".map");
    if (!map || !map.offsetParent) {
      return;
    }
    var scale = Math.min(1, mapRoom(page) / Number(map.getAttribute("data-width")));
    map.style.transform = scale < 1 ? "scale(" + scale + ")" : "";
    map.parentElement.style.height = scale < 1 ? Number(map.getAttribute("data-height")) * scale + 12 + "px" : "";
  }

  function mapNeedsRedraw(page) {
    var map = page.querySelector(".map");
    var room = mapRoom(page);
    // The server limits the width, so the map may be drawn for another one than requested.
    if (!map || !map.offsetParent || room <= 0 || room === requestedMapRoom) {
      return false;
    }
    // Small growth is ignored: a scrollbar could otherwise come and go with every redraw.
    return room < Number(map.getAttribute("data-width")) || Math.abs(room - Number(page.getAttribute("data-room"))) > MIN_MAP_CHANGE;
  }

  function initMap(page) {
    var timer = 0;
    var last = mapRoom(page);
    new ResizeObserver(function (entries, observer) {
      if (!document.body.contains(page)) {
        observer.disconnect();
        return;
      }
      if (mapRoom(page) === last) {
        return;
      }
      last = mapRoom(page);
      shrinkMap(page);
      clearTimeout(timer);
      timer = setTimeout(function () {
        if (document.body.contains(page) && mapNeedsRedraw(page)) {
          redrawMap(page);
        }
      }, RESIZE_PAUSE_MS);
    }).observe(page.querySelector(".map-room"));
    shrinkMap(page);
    if (mapNeedsRedraw(page)) {
      redrawMap(page);
    }
  }

  function initMaps(root) {
    var page = document.getElementById("service-map");
    if (page && !page._opticInit && (root === document || root.contains(page))) {
      page._opticInit = true;
      initMap(page);
    }
  }

  function closeMapDetails() {
    var close = document.querySelector("#service-map .map-panel .close");
    if (close) {
      close.click();
    }
  }

  function firstVisible(elements) {
    return Array.prototype.find.call(elements, function (el) {
      return el.offsetParent !== null;
    });
  }

  function rememberMap(page) {
    var active = document.activeElement;
    var unconnected = page.querySelector(".unconnected");
    focusedPick = page.contains(active) ? active.getAttribute("data-pick") : "";
    unconnectedOpen = Boolean(unconnected && unconnected.open);
  }

  function restoreMap(page) {
    var unconnected = page.querySelector(".unconnected");
    if (unconnected) {
      unconnected.open = unconnectedOpen;
    }
    var focused = focusedPick && firstVisible(page.querySelectorAll('[data-pick="' + CSS.escape(focusedPick) + '"]'));
    if (focused) {
      focused.focus({ preventScroll: true });
    }
    // A reload or a shared link shows the same selection.
    if (mapChosen) {
      history.replaceState(history.state, "", page.getAttribute("data-url"));
    }
    if (revealSelection) {
      var selected = firstVisible(page.querySelectorAll('.map-box[aria-current="true"], .con-label.sel, tr.sel'));
      var calm = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
      if (selected) {
        selected.scrollIntoView({ block: "nearest", behavior: calm ? "auto" : "smooth" });
      }
    }
    revealSelection = false;
  }

  document.addEventListener("input", function (event) {
    var search = event.target;
    if (search.id !== "map-search") {
      return;
    }
    var known = Array.prototype.some.call(search.list.options, function (option) {
      return option.value === search.value.trim();
    });
    if (known) {
      search.blur();
      search.form.requestSubmit();
    }
  });

  document.addEventListener("click", function (event) {
    if (event.target.closest && event.target.closest(".map-stage") && !event.target.closest("[hx-get]")) {
      closeMapDetails();
    }
  });

  document.addEventListener("keydown", function (event) {
    if (event.key === "Escape") {
      closeMapDetails();
    }
  });

  document.addEventListener("htmx:configRequest", function (event) {
    var page = event.detail.target;
    if (!page || page.id !== "service-map") {
      return;
    }
    var elt = event.detail.elt;
    mapChosen = elt !== page && !elt.hasAttribute("hx-trigger");
    revealSelection = elt.hasAttribute("data-reveal");
    requestedMapRoom = mapRoom(page);
    event.detail.parameters.width = requestedMapRoom;
  });

  document.addEventListener("htmx:beforeSwap", function (event) {
    if (event.detail.target.id === "service-map") {
      rememberMap(event.detail.target);
    }
  });

  /* ---------- Menu: menu.js applies the remembered state before the page is painted ---------- */

  function describeMenu(button) {
    var closed = document.documentElement.classList.contains("menu-closed");
    var label = closed ? "Show menu" : "Hide menu";
    button.setAttribute("aria-expanded", String(!closed));
    button.setAttribute("aria-label", label);
    button.title = closed ? "" : label;
    if (closed) {
      button.setAttribute("data-name", label);
    } else {
      button.removeAttribute("data-name");
    }
  }

  function initMenu(root) {
    root.querySelectorAll(".menu-toggle").forEach(function (button) {
      describeMenu(button);
      button.addEventListener("click", function () {
        var closed = document.documentElement.classList.toggle("menu-closed");
        describeMenu(button);
        try {
          localStorage.setItem("optic-menu", closed ? "closed" : "open");
        } catch (e) {
          // Storage can be blocked; the choice then lasts for this page only.
        }
      });
    });
  }

  function init(root) {
    initMenu(root);
    initMaps(root);
    initFlows(root);
    markDefaultView(root);
    initCharts(root);
    initPauseButtons(root);
  }

  document.addEventListener("change", function (event) {
    var el = event.target;
    if (el.matches && el.matches("[data-autosubmit]") && el.form) {
      el.form.submit();
    }
  });

  document.addEventListener("click", function (event) {
    var copy = event.target.closest && event.target.closest("[data-copy]");
    if (copy && navigator.clipboard) {
      navigator.clipboard.writeText(copy.getAttribute("data-copy")).then(function () {
        var label = copy.textContent;
        copy.textContent = "Copied";
        setTimeout(function () {
          copy.textContent = label;
        }, 1500);
      });
    }
    var span = event.target.closest && event.target.closest("[data-span]");
    if (span) {
      var selected = span.getAttribute("data-span");
      selectedSpan = selected;
      openServiceOf(span);
      document.querySelectorAll(".request-path [data-span]").forEach(function (el) {
        el.setAttribute("aria-pressed", String(el.getAttribute("data-span") === selected));
      });
    }
  });

  /* A link in the details can lead to a step of a closed service. */
  function openServiceOf(link) {
    var service = link.getAttribute("data-service");
    var flow = document.querySelector(".flow");
    if (service && flow && !flow.querySelector('[data-span="' + link.getAttribute("data-span") + '"]')) {
      var toggle = flow.querySelector('[data-toggle="' + service + '"][aria-expanded="false"]');
      if (toggle) {
        toggle.click();
      }
    }
  }

  /* The diagram is drawn for the width of the page and keeps what is selected in the browser. */
  document.addEventListener("htmx:configRequest", function (event) {
    var view = event.detail.target;
    if (!view || view.id !== "flow-view") {
      return;
    }
    // Redrawing for another width is not a choice of the user and leaves the address alone.
    servicesChosen = event.detail.elt !== view;
    requestedRoom = Math.floor(view.querySelector(".flow-stage").clientWidth - 8);
    event.detail.parameters.width = requestedRoom;
    var selected = selectedSpan || view.querySelector('[data-span][aria-pressed="true"]');
    if (selected) {
      event.detail.parameters.spanId = selectedSpan || selected.getAttribute("data-span");
    }
  });

  document.addEventListener("htmx:afterRequest", function (event) {
    var view = event.detail.target;
    if (view && view.classList) {
      view.classList.remove("refitting");
    }
  });

  document.addEventListener("htmx:beforeRequest", function (event) {
    var elt = event.detail && event.detail.elt;
    var searching = document.activeElement && document.activeElement.id === "map-search";
    if (elt && elt.closest && (elt.closest("[data-paused]") || searching) && elt.hasAttribute("hx-trigger")) {
      event.preventDefault();
    }
  });

  document.addEventListener("htmx:afterSwap", function (event) {
    var target = event.detail && event.detail.target;
    var id = target && target.id;
    var swapped = (id && document.getElementById(id)) || target;
    if (swapped && swapped.classList) {
      swapped.classList.add("refreshed");
      if (id === "flow-view") {
        // A reload or a shared link shows the same services open.
        if (servicesChosen) {
          history.replaceState(history.state, "", swapped.getAttribute("data-url"));
        }
        initFlows(swapped.parentElement);
      }
      init(swapped);
      if (id === "service-map") {
        restoreMap(swapped);
      }
    }
  });

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", function () {
      init(document);
    });
  } else {
    init(document);
  }
})();
