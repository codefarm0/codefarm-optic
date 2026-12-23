package in.codefarm.optic.autoconfigure.http;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Adds the trace id to every traced response, so that a caller can report it (LLD §19.8). Must run inside Spring's
 * server observation filter, which starts the trace.
 */
public final class OpticTraceIdHeaderFilter extends OncePerRequestFilter {

    private final String header;

    public OpticTraceIdHeaderFilter(String header) {
        this.header = header;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SpanContext trace = Span.current().getSpanContext();
        if (trace.isValid()) {
            // Before the chain: the response may be committed when it returns.
            response.setHeader(header, trace.getTraceId());
        }
        chain.doFilter(request, response);
    }
}
