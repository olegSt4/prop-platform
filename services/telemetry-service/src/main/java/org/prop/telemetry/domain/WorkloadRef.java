package org.prop.telemetry.domain;

public record WorkloadRef(String clusterRef, String namespace, String deploymentName) {
}
