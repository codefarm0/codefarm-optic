package in.codefarm.optic.autoconfigure.http;

import java.util.regex.Pattern;

/** Recognises addresses and host names of the local machine. */
public final class Loopback {

    /** Complete IPv4 addresses only: {@code 127.example.com} is a name anyone can register. */
    private static final Pattern IPV4 = Pattern.compile("127(\\.\\d{1,3}){3}");

    private static final Pattern PORT = Pattern.compile(":\\d+$");

    private Loopback() {}

    public static boolean isAddress(String address) {
        String plain =
                address.startsWith("[") && address.endsWith("]") ? address.substring(1, address.length() - 1) : address;
        String ipv4 = plain.startsWith("::ffff:") ? plain.substring("::ffff:".length()) : plain;
        return plain.equals("::1")
                || plain.equals("0:0:0:0:0:0:0:1")
                || IPV4.matcher(ipv4).matches();
    }

    /** Whether the value of a {@code Host} header names the local machine. */
    public static boolean isHost(String header) {
        String host = header.endsWith("]") ? header : PORT.matcher(header).replaceFirst("");
        return host.equalsIgnoreCase("localhost") || isAddress(host);
    }
}
