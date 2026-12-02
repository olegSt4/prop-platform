package org.prop.stub.kubernetes;

import java.util.List;

record Topology(String applicationName, List<Edge> edges) {

    record Edge(String sourceDeploymentName, String targetDeploymentName) {
    }
}
