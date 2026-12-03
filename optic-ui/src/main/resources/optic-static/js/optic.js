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

  function init(root) {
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
    var span = event.target.closest && event.target.closest(".span-row");
    if (span) {
      span.parentElement.querySelectorAll(".span-row").forEach(function (row) {
        row.setAttribute("aria-pressed", String(row === span));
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
