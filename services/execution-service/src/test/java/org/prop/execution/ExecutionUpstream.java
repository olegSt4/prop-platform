package org.prop.execution;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import static org.prop.execution.ExecutionFixtures.*;
import static org.prop.execution.domain.ExecutionTypes.*;

final class ExecutionUpstream implements AutoCloseable {

    private static final String WORKLOADS = "/api/v1/workloads/";
    private static final String POLICIES = "/api/v1/policies/";
    private final HttpServer server;
    private final Map<UUID, Workload> workloads = new ConcurrentHashMap<>();
    private final Map<UUID, Policy> policies = new ConcurrentHashMap<>();
    private final Map<String, ReplicaState> states = new ConcurrentHashMap<>();
    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicInteger writes = new AtomicInteger();
    private final AtomicInteger infrastructureReads = new AtomicInteger();
    volatile int workloadStatus;
    volatile int policyStatus;
    volatile int readyAfter;
    volatile Mutation mutation;
    volatile int lastTarget;
    private volatile ObjectMapper json;
    private final Map<String, Integer> remainingReads = new ConcurrentHashMap<>();

    ExecutionUpstream() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::serve);
            server.start();
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    void reset(ObjectMapper json) {
        this.json = json;
        workloads.clear();
        policies.clear();
        states.clear();
        remainingReads.clear();
        register(WORKLOAD, READY);
        reads.set(0);
        writes.set(0);
        infrastructureReads.set(0);
        workloadStatus = 200;
        policyStatus = 200;
        readyAfter = 2;
        mutation = Mutation.ACCEPT;
        lastTarget = -1;
    }

    void register(Identity identity, ReplicaState state) {
        workload(identity.workloadId(), new Workload(identity, true, state));
        policy(identity.workloadId(), ExecutionFixtures.policy(identity, 1, true, 60));
        state(identity, state);
    }

    void workload(UUID id, Workload value) { workloads.put(id, value); }

    void policy(UUID id, Policy value) { policies.put(id, value); }

    void state(Identity identity, ReplicaState state) { states.put(identity.clusterRef(), state); }

    ReplicaState state(Identity identity) { return states.get(identity.clusterRef()); }

    int reads() { return reads.get(); }

    int writes() { return writes.get(); }

    int infrastructureReads() { return infrastructureReads.get(); }

    String baseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith(WORKLOADS)) {
                infrastructureReads.incrementAndGet();
                send(exchange, workloadStatus, workloads.get(UUID.fromString(path.substring(WORKLOADS.length()))));
            } else if (path.startsWith(POLICIES)) {
                send(exchange, policyStatus, policies.get(UUID.fromString(path.substring(POLICIES.length()))));
            } else {
                serveKubernetes(exchange, path);
            }
        }
    }

    private void serveKubernetes(HttpExchange exchange, String path) throws IOException {
        String[] segments = path.split("/");
        if (segments.length < 8 || !segments[3].equals("clusters") || !segments[5].equals("deployments")
                || !"shop".equals(segments[6]) || !"order-service".equals(segments[7])) {
            send(exchange, 404, null);
            return;
        }
        String cluster = segments[4];
        ReplicaState state = states.get(cluster);
        if (state == null) {
            send(exchange, 404, null);
            return;
        }
        if (exchange.getRequestMethod().equals("PUT") && segments.length == 9 && segments[8].equals("replicas")) {
            writes.incrementAndGet();
            var body = json.readTree(exchange.getRequestBody());
            lastTarget = body.size() == 1 && body.path("desiredReplicas").isIntegralNumber()
                    ? body.path("desiredReplicas").intValue() : -1;
            if (lastTarget < 0 || mutation == Mutation.REJECT) {
                send(exchange, 409, null);
                return;
            }
            state = new ReplicaState(lastTarget, state.readyReplicas());
            states.put(cluster, state);
            remainingReads.put(cluster, readyAfter);
            if (mutation == Mutation.DISCONNECT) {
                return; // The change was applied before the response was lost.
            }
        } else if (exchange.getRequestMethod().equals("GET") && segments.length == 8) {
            reads.incrementAndGet();
            Integer remaining = remainingReads.computeIfPresent(cluster, (ignored, count) -> count - 1);
            if (remaining != null && remaining <= 0) {
                state = new ReplicaState(state.desiredReplicas(), state.desiredReplicas());
                states.put(cluster, state);
                remainingReads.remove(cluster);
            }
        } else {
            send(exchange, 404, null);
            return;
        }
        send(exchange, 200, Map.of("namespace", "shop", "deploymentName", "order-service",
                "applicationName", "online-store", "desiredReplicas", state.desiredReplicas(),
                "readyReplicas", state.readyReplicas()));
    }

    private void send(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = status == 200 && body != null ? json.writeValueAsBytes(body)
                : "{}".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status == 200 && body == null ? 404 : status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() { server.stop(0); }

    enum Mutation { ACCEPT, REJECT, DISCONNECT }
}
