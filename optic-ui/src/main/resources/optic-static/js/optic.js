/* Codefarm Optic UI behaviour: charts (uPlot), pause/resume of live fragments, small helpers.
   No inline scripts are needed, so the UI works under a strict script-src CSP. */
(function () {
  "use strict";

  document.documentElement.classList.add("js");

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
  var MIN_FLOW_SCALE = 0.82;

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
        target: last ? flow.querySelector('[data-id="end"]') : node && flow.querySelector('.node[data-id="' + node + '"]'),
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
    var bar = view.querySelector(".flow-bar");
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

    function fit() {
      var room = flow.parentElement.clientWidth - 16;
      if (room <= 0) {
        return;
      }
      var scale = Math.min(1, Math.max(MIN_FLOW_SCALE, room / width));
      flow.style.transform = "scale(" + scale + ")";
      flow.style.marginRight = -(1 - scale) * width + "px";
      flow.style.marginBottom = -(1 - scale) * height + "px";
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
    bar.hidden = false;
    fit();
    window.addEventListener("resize", fit);

    var visible = flow.offsetParent !== null;
    if (visible && !window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      begin();
    } else {
      caption.textContent = "Calls of one step read from top to bottom. Select a step for details.";
    }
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

  function init(root) {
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
      span.closest(".request-path").querySelectorAll("[data-span]").forEach(function (el) {
        el.setAttribute("aria-pressed", String(el.getAttribute("data-span") === selected));
      });
    }
  });

  document.addEventListener("htmx:beforeRequest", function (event) {
    var elt = event.detail && event.detail.elt;
    if (elt && elt.closest && elt.closest("[data-paused]") && elt.hasAttribute("hx-trigger")) {
      event.preventDefault();
    }
  });

  document.addEventListener("htmx:afterSwap", function (event) {
    var target = event.detail && event.detail.target;
    var id = target && target.id;
    var swapped = (id && document.getElementById(id)) || target;
    if (swapped && swapped.classList) {
      swapped.classList.add("refreshed");
      init(swapped);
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
