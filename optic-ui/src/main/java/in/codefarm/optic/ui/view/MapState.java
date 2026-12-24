package in.codefarm.optic.ui.view;

import in.codefarm.optic.query.ServiceConnection;
import in.codefarm.optic.query.ServiceMap;
import in.codefarm.optic.query.ServiceMapSelection;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What the service map page shows; every link on the page leads to another state.
 *
 * @param view {@code map}, {@code list} or empty for the one that fits the screen
 * @param selection what is selected
 * @param focus service shown alone with its direct connections, or {@code null} for the whole map
 */
public record MapState(
        String view,
        ServiceMapSelection selection,
        @Nullable String focus) {

    public static final String MAP = "map";
    public static final String LIST = "list";

    public boolean showsMap() {
        return !view.equals(LIST);
    }

    public boolean showsList() {
        return !view.equals(MAP);
    }

    public MapState as(String otherView) {
        return new MapState(otherView, selection, focus);
    }

    /** Selects a service, or clears the selection if it is the selected one. */
    public MapState toggle(String service) {
        return selection.isService(service) ? clear() : select(service);
    }

    /** Selects a connection, or clears the selection if it is the selected one. */
    public MapState toggle(ServiceConnection connection) {
        return selection.isConnection(connection) ? clear() : select(connection);
    }

    public MapState select(String service) {
        return new MapState(view, new ServiceMapSelection.Service(service), focus);
    }

    public MapState select(ServiceConnection connection) {
        return new MapState(view, new ServiceMapSelection.Connection(connection.caller(), connection.called()), focus);
    }

    public MapState clear() {
        return new MapState(view, ServiceMapSelection.none(), focus);
    }

    public MapState focusOn(String service) {
        return new MapState(view, selection, service);
    }

    public MapState wholeMap() {
        return new MapState(view, selection, null);
    }

    /** The same state without what is not on the map, for example after choosing a shorter time range. */
    public MapState validFor(ServiceMap map) {
        ServiceMapSelection valid = switch (selection) {
            case ServiceMapSelection.Service(String name) ->
                map.find(name)
                        .<ServiceMapSelection>map(ServiceMapSelection.Service::new)
                        .orElse(ServiceMapSelection.none());
            case ServiceMapSelection.Connection(String caller, String called) ->
                map.between(caller, called).isPresent() ? selection : ServiceMapSelection.none();
            case ServiceMapSelection.None none -> none;
        };
        boolean focusShowsSelection =
                focus != null && map.isKnown(focus) && (valid.isEmpty() || shows(map.around(focus), valid));
        return new MapState(view, valid, focusShowsSelection ? focus : null);
    }

    private static boolean shows(ServiceMap shown, ServiceMapSelection selection) {
        return shown.connections().stream().anyMatch(selection::highlights);
    }

    /** URL parameters that lead back to this state. */
    public Map<String, Object> params() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("view", view);
        switch (selection) {
            case ServiceMapSelection.Service(String name) -> params.put("name", name);
            case ServiceMapSelection.Connection(String caller, String called) -> {
                params.put("from", caller);
                params.put("to", called);
            }
            case ServiceMapSelection.None none -> {
                // nothing to add
            }
        }
        if (focus != null) {
            params.put("focus", focus);
        }
        return params;
    }
}
