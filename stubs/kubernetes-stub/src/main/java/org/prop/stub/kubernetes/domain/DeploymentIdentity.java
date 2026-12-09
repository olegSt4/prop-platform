package org.prop.stub.kubernetes.domain;

public record DeploymentIdentity(String clusterRef, String namespace, String deploymentName) {
}
