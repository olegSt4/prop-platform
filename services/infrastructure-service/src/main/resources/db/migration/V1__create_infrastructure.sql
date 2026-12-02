CREATE TABLE clusters (
    id uuid PRIMARY KEY,
    cluster_ref text NOT NULL UNIQUE CHECK (btrim(cluster_ref) <> ''),
    name text NOT NULL CHECK (btrim(name) <> '')
);

CREATE TABLE applications (
    id uuid PRIMARY KEY,
    cluster_id uuid NOT NULL REFERENCES clusters (id),
    name text NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (cluster_id, name),
    UNIQUE (cluster_id, id)
);

CREATE TABLE managed_workloads (
    id uuid PRIMARY KEY,
    cluster_id uuid NOT NULL,
    application_id uuid NOT NULL,
    namespace text NOT NULL CHECK (btrim(namespace) <> ''),
    deployment_name text NOT NULL CHECK (btrim(deployment_name) <> ''),
    FOREIGN KEY (cluster_id, application_id) REFERENCES applications (cluster_id, id),
    UNIQUE (cluster_id, namespace, deployment_name),
    UNIQUE (application_id, id)
);

CREATE TABLE topology_edges (
    id uuid PRIMARY KEY,
    application_id uuid NOT NULL REFERENCES applications (id),
    source_workload_id uuid NOT NULL,
    target_workload_id uuid NOT NULL,
    FOREIGN KEY (application_id, source_workload_id) REFERENCES managed_workloads (application_id, id),
    FOREIGN KEY (application_id, target_workload_id) REFERENCES managed_workloads (application_id, id),
    UNIQUE (application_id, source_workload_id, target_workload_id)
);

CREATE INDEX topology_edges_target_idx ON topology_edges (application_id, target_workload_id);
