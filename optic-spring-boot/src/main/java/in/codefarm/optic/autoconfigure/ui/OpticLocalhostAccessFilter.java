package in.codefarm.optic.autoconfigure.ui;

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

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isLoopback(request.getRemoteAddr())) {
            chain.doFilter(request, response);
        } else {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Optic UI is only available from localhost");
        }
    }

    static boolean isLoopback(String address) {
        String normalized =
                address.startsWith("[") && address.endsWith("]") ? address.substring(1, address.length() - 1) : address;
        return normalized.startsWith("127.")
                || normalized.equals("::1")
                || normalized.equals("0:0:0:0:0:0:0:1")
                || normalized.equals("::ffff:127.0.0.1");
    }
}
