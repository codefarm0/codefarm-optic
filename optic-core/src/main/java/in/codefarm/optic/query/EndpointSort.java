package in.codefarm.optic.query;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/** Sort orders for the endpoints table; all descending. */
public enum EndpointSort {
    REQUESTS("rpm", Comparator.comparingLong(EndpointRow::requests)),
    P95("p95", Comparator.comparing(EndpointRow::p95)),
    ERROR_RATE("errors", Comparator.comparingDouble(EndpointRow::errorRate));

    private final String parameter;
    private final Comparator<EndpointRow> ascending;

    EndpointSort(String parameter, Comparator<EndpointRow> ascending) {
        this.parameter = parameter;
        this.ascending = ascending;
    }

    public static EndpointSort parse(String parameter) {
        String normalized = parameter.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(sort -> sort.parameter.equals(normalized))
                .findFirst()
                .orElse(REQUESTS);
    }

    public String parameter() {
        return parameter;
    }

    Comparator<EndpointRow> comparator() {
        return ascending.reversed().thenComparing(row -> row.endpoint().label());
    }
}
