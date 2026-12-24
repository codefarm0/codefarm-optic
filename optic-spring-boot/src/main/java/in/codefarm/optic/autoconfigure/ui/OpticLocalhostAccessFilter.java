package in.codefarm.optic.autoconfigure.ui;

import in.codefarm.optic.autoconfigure.http.Loopback;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code optic.ui.access=LOCALHOST} without Spring Security: only loopback clients may open the UI, everyone else
 * gets 403 (LLD §11). Behind a reverse proxy, enable {@code server.forward-headers-strategy} so the client address
 * is the real one.
 */
public final class OpticLocalhostAccessFilter extends OncePerRequestFilter {

    private final String ingestPath;

    public OpticLocalhostAccessFilter(String ingestPath) {
        this.ingestPath = ingestPath;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (Loopback.isAddress(request.getRemoteAddr())) {
            chain.doFilter(request, response);
        } else {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Optic UI is only available from localhost");
        }
    }

    /** Services on other machines may send data with a token; that path checks access itself (LLD §20.6). */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().equals(request.getContextPath() + ingestPath);
    }
}
