package org.prop.infrastructure.persistence;

import static org.prop.infrastructure.domain.Registration.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.prop.infrastructure.domain.DiscoveredCluster;
import org.prop.infrastructure.domain.DiscoveredCluster.Deployment;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class InfrastructureStore {

    private final ClusterRepository clusters;
    private final ApplicationRepository applications;
    private final WorkloadRepository workloads;
    private final TopologyEdgeRepository edges;

    InfrastructureStore(ClusterRepository clusters, ApplicationRepository applications,
                        WorkloadRepository workloads, TopologyEdgeRepository edges) {
        this.clusters = clusters;
        this.applications = applications;
        this.workloads = workloads;
        this.edges = edges;
    }

    public boolean hasCluster(String clusterRef) {
        return clusters.existsByClusterRef(clusterRef);
    }

    @Transactional
    public Cluster register(String clusterRef, String name, DiscoveredCluster discovery) {
        ClusterEntity cluster = clusters.saveAndFlush(new ClusterEntity(clusterRef, name));
        Map<String, ApplicationEntity> applicationByName = new HashMap<>();
        ApplicationEntity topologyApp = applications.save(new ApplicationEntity(cluster.id, discovery.topologyApplication()));
        applicationByName.put(topologyApp.name, topologyApp);
        Map<Deployment, WorkloadEntity> workloadByDeployment = new HashMap<>();
        for (Deployment deployment : discovery.deployments()) {
            ApplicationEntity app = applicationByName.computeIfAbsent(deployment.application(),
                    appName -> applications.save(new ApplicationEntity(cluster.id, appName)));
            WorkloadEntity workload = workloads.save(new WorkloadEntity(cluster.id, app.id,
                    deployment.namespace(), deployment.name()));
            workloadByDeployment.put(deployment, workload);
        }
        applications.flush();
        workloads.flush();
        edges.saveAll(discovery.edges().stream().map(edge -> new TopologyEdgeEntity(topologyApp.id,
                workloadByDeployment.get(edge.source()).id, workloadByDeployment.get(edge.target()).id)).toList());
        return cluster(cluster);
    }

    public List<Cluster> clusters() {
        return clusters.findAll(Sort.by("clusterRef")).stream().map(InfrastructureStore::cluster).toList();
    }

    @Transactional(readOnly = true)
    public List<Identity> workloads(UUID clusterId, UUID applicationId) {
        Specification<WorkloadEntity> filters = (root, query, builder) -> builder.and(
                clusterId == null ? builder.conjunction() : builder.equal(root.get("clusterId"), clusterId),
                applicationId == null ? builder.conjunction() : builder.equal(root.get("applicationId"), applicationId));
        Map<UUID, String> clusterRefs = new HashMap<>();
        return workloads.findAll(filters, Sort.by("clusterId", "namespace", "deploymentName")).stream()
                .map(workload -> identity(workload, clusterRefs.computeIfAbsent(workload.clusterId, this::clusterRef)))
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<Identity> workload(UUID id) {
        return workloads.findById(id).map(workload -> identity(workload, clusterRef(workload.clusterId)));
    }

    @Transactional(readOnly = true)
    public Optional<Topology> topology(UUID applicationId) {
        return applications.findById(applicationId).map(app -> {
            String clusterRef = clusterRef(app.clusterId);
            List<Identity> identities = workloads.findAllByApplicationId(app.id).stream()
                    .map(workload -> identity(workload, clusterRef)).toList();
            List<Edge> topology = edges.findAllByApplicationId(app.id).stream()
                    .map(edge -> new Edge(edge.sourceWorkloadId, edge.targetWorkloadId)).toList();
            return new Topology(app.id, identities, topology);
        });
    }

    private String clusterRef(UUID id) {
        return clusters.findById(id).orElseThrow().clusterRef;
    }

    private static Identity identity(WorkloadEntity entity, String clusterRef) {
        return new Identity(entity.id, entity.clusterId, entity.applicationId, entity.namespace,
                entity.deploymentName, clusterRef);
    }

    private static Cluster cluster(ClusterEntity entity) {
        return new Cluster(entity.id, entity.clusterRef, entity.name);
    }
}
