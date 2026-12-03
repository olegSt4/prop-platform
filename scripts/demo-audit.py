"""Run the Bash suite while auditing copies of the actual RabbitMQ messages."""

import argparse
import base64
import json
import re
import subprocess
import tempfile
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import ProxyHandler, Request, build_opener

ROOT = Path(__file__).resolve().parent.parent
ROUTES = {
    "ForecastCreated": "forecast.created",
    "ResourcePlanCreated": "plan.created",
    "ExecutionStarted": "execution.started",
    "ExecutionCompleted": "execution.completed",
    "ExecutionFailed": "execution.failed",
}
WORKLOAD = "workloadId clusterId applicationId namespace deploymentName clusterRef"
REPLICAS = "desiredReplicas readyReplicas"


def check(condition, description):
    if not condition:
        raise ValueError(description)


def fields(node, names):
    check(isinstance(node, dict) and set(node) == set(names.split()), f"Expected fields {names}")


def subset(node, names):
    return {name: node[name] for name in names.split()}


def login(env_file):
    # The approved verification file has simple generated values. Keep them in memory.
    keys = {"RABBITMQ_USER", "RABBITMQ_PASSWORD", "RABBITMQ_VHOST"}
    settings = {}
    for line in env_file.read_text().splitlines():
        name, _, value = line.partition("=")
        if name in keys:
            settings[name] = value.strip().strip("'\042")
    return (
        settings.get("RABBITMQ_USER", "prop"),
        settings["RABBITMQ_PASSWORD"],
        settings.get("RABBITMQ_VHOST", "prop"),
    )


class AuditQueue:
    def __init__(self, port, credentials):
        user, password, vhost = credentials
        auth = base64.b64encode(f"{user}:{password}".encode()).decode()
        self.authorization = f"Basic {auth}"
        self.url = f"http://127.0.0.1:{port}/api"
        self.vhost = quote(vhost, safe="")
        self.name = "prop.m8.audit." + uuid.uuid4().hex
        self.queue = f"/queues/{self.vhost}/{self.name}"
        self.created = False
        self.opener = build_opener(ProxyHandler({}))

    def request(self, method, path, body=None):
        req = Request(
            self.url + path, method=method, data=None if body is None else json.dumps(body).encode(),
            headers={"Authorization": self.authorization, "Content-Type": "application/json"},
        )
        try:
            with self.opener.open(req, timeout=10) as response:
                data = response.read()
                return json.loads(data) if data else None
        except HTTPError as exc:
            if method == "DELETE" and exc.code == 404:
                return None
            raise RuntimeError(f"Audit broker {method} {path} failed with HTTP {exc.code}") from None

    def create(self):
        # RabbitMQ 4.4 disables non-durable, non-exclusive queues by default.
        self.request("PUT", self.queue,
                     {"durable": True, "auto_delete": False, "arguments": {"x-expires": 900000}})
        self.created = True
        path = f"/bindings/{self.vhost}/e/prop.events/q/{self.name}"
        for route in ROUTES.values():
            self.request("POST", path, {"routing_key": route, "arguments": {}})

    def read(self):
        result = []
        while True:
            batch = self.request("POST", self.queue + "/get", {
                "count": 100, "ackmode": "ack_requeue_false", "encoding": "auto", "truncate": 2097152,
            })
            for message in batch:
                props = message["properties"]
                result.append({
                    "routingKey": message["routing_key"], "contentType": props.get("content_type"),
                    "deliveryMode": props.get("delivery_mode"),
                    # Capture header names only so metadata values cannot escape into evidence.
                    "headerNames": sorted(props.get("headers", {})), "envelope": json.loads(message["payload"]),
                })
            if len(batch) < 100:
                return result

    def remove(self):
        self.request("DELETE", self.queue)


def validate_outcome(events, record):
    forecast = record["forecast"]
    plan = record["plan"]
    operation = record["operation"]
    corr = forecast["correlationId"]
    for event in events.values():
        fields(event, "eventId correlationId schemaVersion eventType occurredAt payload")
        check(event["schemaVersion"] == 1 and event["correlationId"] == corr, "Envelope identity")
        uuid.UUID(event["eventId"])
        check(event["occurredAt"], "Envelope timestamp")
    if forecast.get("status") == 422:
        check(not events, "Stale request emitted a broker event")
        return
    wanted = {"ForecastCreated"}
    if operation:
        wanted.update({"ResourcePlanCreated", "ExecutionStarted",
                       "ExecutionCompleted" if operation["status"] == "COMPLETED" else "ExecutionFailed"})
    check(set(events) == wanted, "Wrong event types for " + corr)
    actual_forecast = events["ForecastCreated"]["payload"]
    fields(actual_forecast, "forecastId correlationId workload model topology windowStart windowEnd predicted generatedAt targetAt validUntil")
    fields(actual_forecast["workload"], WORKLOAD)
    fields(actual_forecast["model"], "modelId version type parameters")
    fields(actual_forecast["model"]["parameters"], "windowSize forecastHorizonSeconds")
    fields(actual_forecast["predicted"], "rps cpuPercent networkBytesPerSecond")
    topology = actual_forecast["topology"]
    fields(topology, "applicationId workloads edges")
    for identity in topology["workloads"]:
        fields(identity, WORKLOAD)
    for edge in topology["edges"]:
        fields(edge, "sourceWorkloadId targetWorkloadId")
    check(actual_forecast == plan["forecast"] and actual_forecast["forecastId"] == forecast["forecastId"]
          and actual_forecast["workload"]["workloadId"] == forecast["workloadId"], "Forecast/plan identity")
    if not operation:
        return
    planned = events["ResourcePlanCreated"]["payload"]
    plan_fields = "planId correlationId forecast policy expectedState targetReplicas decision warnings createdAt expiresAt"
    fields(planned, plan_fields)
    fields(planned["policy"], "workloadId policyId version settings")
    fields(planned["policy"]["settings"], "minReplicas maxReplicas maxRpsPerReplica cooldownSeconds enabled")
    fields(planned["expectedState"], REPLICAS)
    check(planned == subset(plan, plan_fields), "Resource plan wire snapshot")
    started = events["ExecutionStarted"]
    fields(started["payload"], "operationId planId workload startedAt")
    fields(started["payload"]["workload"], WORKLOAD)
    check(started["payload"] == (subset(operation, "operationId planId workload") | {"startedAt": started["occurredAt"]}),
          "Execution start identity")
    terminal_type = "ExecutionCompleted" if operation["status"] == "COMPLETED" else "ExecutionFailed"
    terminal = events[terminal_type]
    terminal_fields = "operationId planId workload targetReplicas observedState completedAt reason"
    fields(terminal["payload"], terminal_fields)
    fields(terminal["payload"]["workload"], WORKLOAD)
    fields(terminal["payload"]["observedState"], REPLICAS)
    check(terminal["payload"] == subset(operation, terminal_fields)
          and terminal["occurredAt"] == operation["completedAt"], "Execution terminal result")


def audit(results, messages):
    scenarios = [row for row in results["scenarios"] if row["result"] == "PASS"]
    expected = {}
    for row in scenarios:
        corr = row["forecast"]["correlationId"]
        check(corr not in expected, "Scenario correlation ID was reused")
        expected[corr] = (row["id"], row)
        if row["prerequisite"]:
            item = row["prerequisite"]
            corr = item["forecast"]["correlationId"]
            check(corr not in expected, "Prerequisite correlation ID was reused")
            expected[corr] = (row["id"] + "-prerequisite", item)
    by_correlation = {identifier: {} for identifier in expected}
    receipts = []
    ids = set()
    for message in messages:
        event = message["envelope"]
        corr = event.get("correlationId")
        if corr not in expected:
            continue
        name = event["eventType"]
        check(message["routingKey"] == ROUTES[name] and message["contentType"] == "application/json"
              and message["deliveryMode"] == 2, "AMQP route or persistence metadata")
        check(not any(re.search(r"(typeid|javatype|class)", header, re.I) for header in message["headerNames"]),
              "Unexpected Java class-name metadata")
        check(event["eventId"] not in ids and name not in by_correlation[corr], "Duplicate audited event")
        ids.add(event["eventId"])
        by_correlation[corr][name] = event
        receipts.append({"case": expected[corr][0], **message})
    for corr, (_, row) in expected.items():
        validate_outcome(by_correlation[corr], row)
    return {"result": "PASS", "correlations": {corr: sorted(entries) for corr, entries in by_correlation.items()},
            "events": receipts}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--env-file", required=True, type=Path, help="Local demo environment file")
    parser.add_argument("--port", default=15672, type=int)
    parser.add_argument("scenario", default="all", nargs="?")
    args = parser.parse_args()
    evidence = ROOT / "docs/evidence"
    evidence.mkdir(parents=True, exist_ok=True)
    timestamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    run = Path(tempfile.mkdtemp(prefix=f"m8-audit-{timestamp}-", dir=evidence))
    queue = AuditQueue(args.port, login(args.env_file))
    print(f"Audit directory {run}", flush=True)
    try:
        queue.create()
        process = subprocess.run(["bash", str(ROOT / "scripts/demo.sh"), args.scenario,
                                  "--evidence-dir", str(run)], timeout=600, check=False)
        result_path, = run.glob("*/results.json")
        results = json.loads(result_path.read_text())
        messages = queue.read()
        try:
            report = audit(results, messages)
        except (ValueError, KeyError, TypeError) as exc:
            # Keep the failure diagnosis concise and free of broker credentials.
            report = {"result": "FAIL", "error": str(exc)}
        if process.returncode:
            report["result"] = "FAIL"
            report["demoExit"] = process.returncode
        (run / "amqp.json").write_text(json.dumps(report, indent=2) + "\n")
        count = len(report.get("events", []))
        print(f"AMQP {report['result']}, {count} validated messages", flush=True)
        return 0 if report["result"] == "PASS" else 1
    finally:
        if queue.created:
            queue.remove()


if __name__ == "__main__":
    raise SystemExit(main())
