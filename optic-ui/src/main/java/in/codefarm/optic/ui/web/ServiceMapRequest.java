package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.ServiceMapOptions;
import in.codefarm.optic.query.ServiceMapSelection;
import in.codefarm.optic.ui.view.MapState;
import org.jspecify.annotations.Nullable;

/**
 * URL parameters of the service map.
 *
 * @param view {@code map} or {@code list}
 * @param name selected service
 * @param from caller of the selected connection
 * @param to called service of the selected connection
 * @param focus service to show alone with its direct connections
 * @param width space the browser has for the map
 */
record ServiceMapRequest(
        @Nullable String view,
        @Nullable String name,
        @Nullable String from,
        @Nullable String to,
        @Nullable String focus,
        @Nullable Integer width) {

    MapState state() {
        boolean chosen = MapState.MAP.equals(view) || MapState.LIST.equals(view);
        return new MapState(chosen ? view : "", selection(), focus);
    }

    ServiceMapOptions options(MapState state) {
        return new ServiceMapOptions(
                width == null ? ServiceMapOptions.DEFAULT_WIDTH : width, state.selection(), state.focus());
    }

    private ServiceMapSelection selection() {
        if (name != null && !name.isBlank()) {
            return new ServiceMapSelection.Service(name.strip());
        }
        return from == null || to == null ? ServiceMapSelection.none() : new ServiceMapSelection.Connection(from, to);
    }
}
