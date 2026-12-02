package org.prop.infrastructure.api;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.prop.infrastructure.application.InfrastructureService;
import org.prop.infrastructure.domain.Registration;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class InfrastructureController {

    private final InfrastructureService service;

    InfrastructureController(InfrastructureService service) {
        this.service = service;
    }

    @PostMapping("/clusters")
    @ResponseStatus(HttpStatus.CREATED)
    Cluster register(@Valid @RequestBody RegisterCluster request) {
        return Cluster.from(service.register(request.clusterRef(), request.name()));
    }

    @GetMapping("/clusters")
    List<Cluster> clusters() {
        return service.clusters().stream().map(Cluster::from).toList();
    }

    @GetMapping("/workloads")
    List<Workload> workloads(@RequestParam(required = false) UUID clusterId,
                             @RequestParam(required = false) UUID applicationId) {
        return service.workloads(clusterId, applicationId).stream().map(Workload::from).toList();
    }

    @GetMapping("/workloads/{id}")
    Workload workload(@PathVariable UUID id) {
        return Workload.from(service.workload(id));
    }

    @GetMapping("/applications/{id}/topology")
    Topology topology(@PathVariable UUID id) {
        Registration.Topology topology = service.topology(id);
        return new Topology(topology.applicationId(), topology.workloads().stream().map(Identity::from).toList(),
                topology.edges().stream().map(edge -> new Edge(edge.sourceWorkloadId(), edge.targetWorkloadId())).toList());
    }

    record RegisterCluster(@NotBlank String clusterRef, @NotBlank String name) {
    }

    record Cluster(UUID clusterId, String clusterRef, String name) {
        static Cluster from(Registration.Cluster cluster) {
            return new Cluster(cluster.clusterId(), cluster.clusterRef(), cluster.name());
        }
    }

    record Identity(UUID workloadId, UUID clusterId, UUID applicationId, String namespace,
                    String deploymentName, String clusterRef) {
        static Identity from(Registration.Identity identity) {
            return new Identity(identity.workloadId(), identity.clusterId(), identity.applicationId(), identity.namespace(),
                    identity.deploymentName(), identity.clusterRef());
        }
    }

    record Workload(Identity identity, boolean authorized, ReplicaState state) {
        static Workload from(Registration.Workload workload) {
            return new Workload(Identity.from(workload.identity()), workload.authorized(),
                    new ReplicaState(workload.state().desiredReplicas(), workload.state().readyReplicas()));
        }
    }

    record ReplicaState(int desiredReplicas, int readyReplicas) {
    }

    record Topology(UUID applicationId, List<Identity> workloads, List<Edge> edges) {
    }

    record Edge(UUID sourceWorkloadId, UUID targetWorkloadId) {
    }
}
