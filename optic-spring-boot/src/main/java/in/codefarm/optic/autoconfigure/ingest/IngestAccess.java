package in.codefarm.optic.autoconfigure.ingest;

import in.codefarm.optic.autoconfigure.http.Loopback;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Who may send data to this Optic (LLD §20.6): with a token whoever knows it, without one only this machine. */
final class IngestAccess {

    private static final String BEARER = "Bearer ";

    private final byte @Nullable [] token;

    IngestAccess(@Nullable String token) {
        this.token = token == null ? null : token.getBytes(StandardCharsets.UTF_8);
    }

    Decision check(HttpServletRequest request) {
        if (token == null) {
            return isFromThisMachine(request) ? Decision.ALLOWED : Decision.TOKEN_NEEDED;
        }
        String header = request.getHeader("Authorization");
        boolean matches = header != null
                && header.startsWith(BEARER)
                && MessageDigest.isEqual(
                        token, header.substring(BEARER.length()).getBytes(StandardCharsets.UTF_8));
        return matches ? Decision.ALLOWED : Decision.WRONG_TOKEN;
    }

    /**
     * Behind a reverse proxy on this machine every client has a loopback address, and a website can point its own host
     * name at 127.0.0.1. So the address alone proves nothing.
     */
    private static boolean isFromThisMachine(HttpServletRequest request) {
        String host = request.getHeader("Host");
        return Loopback.isAddress(request.getRemoteAddr())
                && host != null
                && Loopback.isHost(host)
                && Collections.list(request.getHeaderNames()).stream().noneMatch(IngestAccess::isForwardingHeader);
    }

    private static boolean isForwardingHeader(String name) {
        String lowerCase = name.toLowerCase(Locale.ROOT);
        return lowerCase.equals("forwarded") || lowerCase.startsWith("x-forwarded-");
    }

    enum Decision {
        ALLOWED,
        TOKEN_NEEDED,
        WRONG_TOKEN
    }
}
