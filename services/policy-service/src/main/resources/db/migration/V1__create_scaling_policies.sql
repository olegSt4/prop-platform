CREATE TABLE scaling_policies (
    id uuid PRIMARY KEY,
    workload_id uuid NOT NULL UNIQUE,
    version bigint NOT NULL CHECK (version >= 1),
    min_replicas integer NOT NULL CHECK (min_replicas >= 1),
    max_replicas integer NOT NULL CHECK (max_replicas >= min_replicas),
    max_rps_per_replica double precision NOT NULL
        CHECK (max_rps_per_replica > 0 AND max_rps_per_replica < 'Infinity'::double precision),
    cooldown_seconds integer NOT NULL CHECK (cooldown_seconds >= 0),
    enabled boolean NOT NULL
);
