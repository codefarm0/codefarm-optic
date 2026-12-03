package in.codefarm.optic.ui.web;

import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.query.LogCriteria;
import in.codefarm.optic.query.LogQuery;
import in.codefarm.optic.ui.view.UiContext;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class LogsController {

    static final int PAGE_SIZE = 200;

    private final LogQuery logs;

    public LogsController(LogQuery logs) {
        this.logs = logs;
    }

    @GetMapping("/logs")
    public String page(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "level", defaultValue = "") String level,
            @RequestParam(name = "q", defaultValue = "") String text,
            @RequestParam(name = "traceId", defaultValue = "") String traceId,
            @RequestParam(name = "before", defaultValue = "") String before,
            Model model) {
        addLines(ui, level, text, traceId, before, model);
        model.addAttribute("levels", Arrays.asList(LogLevel.values()).reversed());
        return "optic/logs";
    }

    @GetMapping("/fragments/logs")
    public String tail(
            @ModelAttribute("ui") UiContext ui,
            @RequestParam(name = "level", defaultValue = "") String level,
            @RequestParam(name = "q", defaultValue = "") String text,
            @RequestParam(name = "traceId", defaultValue = "") String traceId,
            @RequestParam(name = "before", defaultValue = "") String before,
            Model model) {
        addLines(ui, level, text, traceId, before, model);
        return "optic/logs :: console";
    }

    private void addLines(UiContext ui, String level, String text, String traceId, String before, Model model) {
        LogLevel minLevel = parseLevel(level);
        Instant cursor = parseInstant(before);
        var criteria =
                new LogCriteria(ui.scope(), minLevel, blankToNull(text), blankToNull(traceId), cursor, PAGE_SIZE);
        model.addAttribute("page", logs.search(criteria));
        model.addAttribute("level", minLevel == null ? "" : minLevel.name());
        model.addAttribute("q", text);
        model.addAttribute("traceId", traceId);
        model.addAttribute("before", cursor == null ? "" : cursor.toString());
        model.addAttribute("live", cursor == null);
    }

    private static @Nullable LogLevel parseLevel(String level) {
        if (level.isBlank()) {
            return null;
        }
        try {
            return LogLevel.valueOf(level.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static @Nullable Instant parseInstant(String value) {
        if (value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static @Nullable String blankToNull(String value) {
        return value.isBlank() ? null : value.trim();
    }
}
