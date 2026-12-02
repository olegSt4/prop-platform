package org.prop.stub.kubernetes;

record ExternalDeployment(String namespace, String deploymentName, String applicationName,
                          int desiredReplicas, int readyReplicas) {
}
