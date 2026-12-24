package in.codefarm.optic.ui.web;

import in.codefarm.optic.query.FlowOptions;
import in.codefarm.optic.query.OpenServices;
import org.jspecify.annotations.Nullable;

/**
 * URL parameters of the Flow view.
 *
 * @param width space the browser has for the diagram
 * @param open services that show their steps, as written by {@link OpenServices#toParameter()}
 * @param all whether to draw every step
 */
record FlowRequest(
        @Nullable Integer width,
        @Nullable String open,
        @Nullable Boolean all) {

    FlowOptions options() {
        return new FlowOptions(
                width == null ? FlowOptions.DEFAULT_WIDTH : width,
                OpenServices.parse(open == null ? "" : open),
                Boolean.TRUE.equals(all));
    }
}
