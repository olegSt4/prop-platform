package org.prop.stub.kubernetes.domain;

public record ExternalDeployment(String namespace, String deploymentName, String applicationName,
                          int desiredReplicas, int readyReplicas) {
}
