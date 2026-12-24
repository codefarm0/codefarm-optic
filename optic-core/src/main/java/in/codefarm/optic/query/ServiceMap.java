package in.codefarm.optic.query;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which services called each other in a time range (LLD §20.8a).
 *
 * @param connections every connection with at least one call, by name
 * @param reporting services that report to this Optic
 */
public record ServiceMap(List<ServiceConnection> connections, Set<String> reporting) {

    public ServiceMap {
        connections = List.copyOf(connections);
        reporting = Set.copyOf(reporting);
    }

    /** Services with a connection, by name. */
    public List<String> services() {
        Set<String> names = new TreeSet<>();
        connections.forEach(connection -> {
            names.add(connection.caller());
            names.add(connection.called());
        });
        return List.copyOf(names);
    }

    /** Services that report here but neither called another service nor were called by one. */
    public List<String> unconnected() {
        Set<String> names = new TreeSet<>(reporting);
        services().forEach(names::remove);
        return List.copyOf(names);
    }

    public boolean isKnown(String service) {
        return connections.stream().anyMatch(connection -> connection.touches(service));
    }

    /** The service with this name, else the first one whose name contains the text. */
    public Optional<String> find(String text) {
        if (isKnown(text)) {
            return Optional.of(text);
        }
        String searched = text.toLowerCase(Locale.ROOT);
        return services().stream()
                .filter(name -> name.toLowerCase(Locale.ROOT).contains(searched))
                .findFirst();
    }

    public boolean reports(String service) {
        return reporting.contains(service);
    }

    /** Calls to the service, busiest first. */
    public List<ServiceConnection> into(String service) {
        return connections.stream()
                .filter(connection -> connection.called().equals(service))
                .sorted(Comparator.comparingLong(ServiceConnection::calls).reversed())
                .toList();
    }

    /** Calls the service makes, busiest first. */
    public List<ServiceConnection> outOf(String service) {
        return connections.stream()
                .filter(connection -> connection.caller().equals(service))
                .sorted(Comparator.comparingLong(ServiceConnection::calls).reversed())
                .toList();
    }

    public Optional<ServiceConnection> between(String caller, String called) {
        return connections.stream()
                .filter(connection -> connection.isBetween(caller, called))
                .findFirst();
    }

    /** Average calls per minute the service receives from other services. */
    public double perMinute(String service) {
        return into(service).stream().mapToDouble(ServiceConnection::perMinute).sum();
    }

    /** Whether calls to the service fail often enough to draw attention to it. */
    public boolean isFailing(String service) {
        return into(service).stream().anyMatch(ServiceConnection::isFailing);
    }

    /** Failing connections, worst first. */
    public List<ServiceConnection> failing() {
        return connections.stream()
                .filter(ServiceConnection::isFailing)
                .sorted(Comparator.comparingDouble(ServiceConnection::errorRate).reversed())
                .toList();
    }

    /** Failing connections first, then the busiest. */
    public List<ServiceConnection> byImportance() {
        return connections.stream()
                .sorted(Comparator.comparing(ServiceConnection::isFailing)
                        .thenComparingLong(ServiceConnection::calls)
                        .reversed())
                .toList();
    }

    /** Only the service and what it is directly connected to. */
    public ServiceMap around(String service) {
        return new ServiceMap(
                connections.stream()
                        .filter(connection -> connection.touches(service))
                        .toList(),
                reporting);
    }

    public ServiceMapDiagram diagram(ServiceMapOptions options) {
        return ServiceMapLayout.diagram(this, options);
    }
}
