package org.prop.stub.kubernetes.domain;

import java.util.List;

public record Topology(String applicationName, List<Edge> edges) {

    public record Edge(String sourceDeploymentName, String targetDeploymentName) {
    }
}
