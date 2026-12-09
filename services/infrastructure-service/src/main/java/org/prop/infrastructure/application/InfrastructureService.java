package org.prop.infrastructure.application;

import java.util.List;
import java.util.UUID;

import org.prop.infrastructure.domain.DiscoveredCluster;
import org.prop.infrastructure.domain.Registration.Cluster;
import org.prop.infrastructure.domain.Registration.Identity;
import org.prop.infrastructure.domain.Registration.Topology;
import org.prop.infrastructure.domain.Registration.Workload;
import org.prop.infrastructure.integration.http.KubernetesAdapter;
import org.prop.infrastructure.persistence.InfrastructureStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class InfrastructureService {

    private final InfrastructureStore store;
    private final KubernetesAdapter kubernetes;

    public InfrastructureService(InfrastructureStore store, KubernetesAdapter kubernetes) {
        this.store = store;
        this.kubernetes = kubernetes;
    }

    public Cluster register(String clusterRef, String name) {
        if (store.hasCluster(clusterRef)) {
            throw duplicate();
        }

        DiscoveredCluster discovery = kubernetes.discover(clusterRef);
        try {
            return store.register(clusterRef, name, discovery);
        } catch (DataIntegrityViolationException error) {
            if (store.hasCluster(clusterRef)) {
                throw duplicate();
            }
            throw error;
        }
    }

    public List<Cluster> clusters() {
        return store.clusters();
    }

    public List<Workload> workloads(UUID clusterId, UUID applicationId) {
        return store.workloads(clusterId, applicationId).stream().map(this::live).toList();
    }

    public Workload workload(UUID id) {
        return live(store.workload(id).orElseThrow(() -> missing("Workload")));
    }

    public Topology topology(UUID id) {
        return store.topology(id).orElseThrow(() -> missing("Application"));
    }

    private Workload live(Identity identity) {
        return new Workload(identity, true, kubernetes.currentState(identity));
    }

    private static ServiceProblem duplicate() {
        return new ServiceProblem(HttpStatus.CONFLICT, "ALREADY_EXISTS", "The cluster is already registered.");
    }

    private static ServiceProblem missing(String resource) {
        return new ServiceProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", resource + " was not found.");
    }
}
