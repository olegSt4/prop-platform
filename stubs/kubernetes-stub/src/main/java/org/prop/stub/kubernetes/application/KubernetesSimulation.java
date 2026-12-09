package org.prop.stub.kubernetes.application;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import org.prop.stub.kubernetes.domain.DeploymentIdentity;
import org.prop.stub.kubernetes.domain.ExternalDeployment;
import org.prop.stub.kubernetes.domain.Topology;
import org.springframework.stereotype.Service;

@Service
public class KubernetesSimulation {

    private static final String DEMO_CLUSTER = "demo-cluster";
    private static final String DENIED_CLUSTER = "demo-denied-cluster";
    private static final String APPLICATION = "online-store";
    private static final int DEFAULT_READINESS_DELAY_SECONDS = 3;
    private static final Topology TOPOLOGY = new Topology(APPLICATION, List.of(
            new Topology.Edge("order-service", "payment-service"),
            new Topology.Edge("order-service", "inventory-service")));

    private final Clock clock;
    private final Map<DeploymentIdentity, ReplicaProgress> deployments = new LinkedHashMap<>();

    public KubernetesSimulation(Clock clock) {
        this.clock = clock;
        reset();
    }

    public void checkAccess(String clusterRef) {
        if (DENIED_CLUSTER.equals(clusterRef)) {
            throw new AccessDenied();
        }
        if (!DEMO_CLUSTER.equals(clusterRef)) {
            throw new NoSuchElementException("Unknown simulated cluster.");
        }
    }

    public Topology topology(String clusterRef) {
        checkAccess(clusterRef);
        return TOPOLOGY;
    }

    public synchronized List<ExternalDeployment> discover(String clusterRef) {
        checkAccess(clusterRef);
        Instant now = clock.instant();
        return deployments.entrySet().stream()
                .filter(entry -> entry.getKey().clusterRef().equals(clusterRef))
                .map(entry -> snapshot(entry.getKey(), entry.getValue(), now))
                .toList();
    }

    public synchronized ExternalDeployment deployment(DeploymentIdentity identity) {
        return snapshot(identity, requireDeployment(identity), clock.instant());
    }

    public synchronized ExternalDeployment scale(DeploymentIdentity identity, int desiredReplicas) {
        ReplicaProgress existing = requireDeployment(identity);
        Instant now = clock.instant();
        if (existing.desiredReplicas() == desiredReplicas) {
            return snapshot(identity, existing, now);
        }
        ReplicaProgress updated = new ReplicaProgress(desiredReplicas, existing.readyAt(now),
                existing.readinessDelaySeconds(), existing.failReadiness(),
                existing.failReadiness() ? null : now.plusSeconds(existing.readinessDelaySeconds()));
        deployments.put(identity, updated);
        return snapshot(identity, updated, now);
    }

    public synchronized void configure(DeploymentIdentity identity, int desiredReplicas, int readyReplicas,
                                int readinessDelaySeconds, boolean failReadiness) {
        requireDeployment(identity);
        deployments.put(identity, new ReplicaProgress(
                desiredReplicas, readyReplicas, readinessDelaySeconds, failReadiness, null));
    }

    public synchronized void reset() {
        deployments.clear();
        seed("order-service", 2);
        seed("payment-service", 1);
        seed("inventory-service", 2);
    }

    private void seed(String deploymentName, int replicas) {
        deployments.put(new DeploymentIdentity(DEMO_CLUSTER, "shop", deploymentName),
                new ReplicaProgress(replicas, replicas, DEFAULT_READINESS_DELAY_SECONDS, false, null));
    }

    private ReplicaProgress requireDeployment(DeploymentIdentity identity) {
        checkAccess(identity.clusterRef());
        ReplicaProgress progress = deployments.get(identity);
        if (progress == null) {
            throw new NoSuchElementException("Unknown simulated deployment.");
        }
        return progress;
    }

    private ExternalDeployment snapshot(DeploymentIdentity identity, ReplicaProgress progress, Instant now) {
        return new ExternalDeployment(identity.namespace(), identity.deploymentName(), APPLICATION,
                progress.desiredReplicas(), progress.readyAt(now));
    }

    private record ReplicaProgress(int desiredReplicas, int initialReadyReplicas, int readinessDelaySeconds,
                                   boolean failReadiness, Instant completesAt) {
        int readyAt(Instant now) {
            return completesAt != null && !now.isBefore(completesAt) ? desiredReplicas : initialReadyReplicas;
        }
    }

    public static class AccessDenied extends RuntimeException {
        AccessDenied() {
            super("Access to the simulated cluster is denied.");
        }
    }
}
