package org.prop.stub.prometheus.domain;

public record WorkloadIdentity(String clusterRef, String namespace, String deploymentName) {
}
