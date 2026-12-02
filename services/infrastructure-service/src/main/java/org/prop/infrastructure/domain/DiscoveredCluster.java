package org.prop.infrastructure.domain;

import java.util.List;

public record DiscoveredCluster(List<Deployment> deployments, String topologyApplication, List<Edge> edges) {

    public record Deployment(String namespace, String name, String application) {
    }

    public record Edge(Deployment source, Deployment target) {
    }
}
