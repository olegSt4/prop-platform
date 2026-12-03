# Transfer to a personal Windows laptop

**Windows Docker Desktop runtime and PowerShell syntax and execution are NOT_TESTED in the delivery environment.**

## Source and separate transfer

Clone the repository URL supplied by the project owner when the approved source is available. Use your own authorized repository access.

```powershell
git clone <approved-repository-url> prop-platform
Set-Location prop-platform
```

The tracked checkout includes the root Maven reactor and Wrapper, Java modules, Docker and Compose files, setup example, demonstration scripts and delivery documents. Transfer these local items separately through an approved channel if needed:

| Item | Destination in your clone |
|---|---|
| `AGENTS.md` | Repository root |
| Approved baseline specifications | Original relative paths in `docs/` |
| Sanitized delivery evidence | A local directory such as `docs/evidence/` |

The development workstation uses repository-local exclusions for `AGENTS.md` and `docs/`. A new clone does not inherit those rules. Keep the separate files outside the tracked tree, or reproduce the approved local exclusions before placing them in the checkout. Keep the original evidence backups intact. Create local settings anew on the laptop. Leave local environment files, workstation configuration, trust stores, credentials, and generated build outputs behind.

## Docker Desktop and local configuration

Use Docker Desktop in Linux-container mode with the Compose plugin and BuildKit. Check the CLI with `docker version` and `docker compose version`. The deployment defines 6.25 GiB of combined container memory limits. For a comfortable local run, allow roughly 8 GiB or more of memory available to Docker and 10 GiB or more of free disk for images, cache, and data. These are planning allowances. Actual use varies. The M9 Ubuntu snapshot used about 2.39 GiB across the running containers.

```powershell
Copy-Item .env.example .env
```

Edit the six password placeholders to fresh synthetic values. Use the same local file when reusing volumes. A change to that file alone leaves initialized database and broker credentials unchanged.

```powershell
docker compose --parallel 1 -p prop build
docker compose -p prop -f compose.yaml -f compose.demo.yaml up --no-build -d --wait --wait-timeout 240
docker compose -p prop -f compose.yaml -f compose.demo.yaml ps
```

The pinned builder compiles all ten images without host Java or Maven. Check that all twelve containers are healthy before running a case. See the [demo guide](DEMO-GUIDE.md) for base startup, exposed ports, and the browser entry points.

```powershell
pwsh -File scripts/demo.ps1 -Scenario E01
pwsh -File scripts/demo.ps1 -Scenario all
Get-ChildItem docs/evidence
```

Open the new run directory's `summary.md`, `results.json`, and `http.jsonl` to review observed results and IDs. Verification on the personal laptop should record PowerShell syntax and runtime separately from Docker health.

## Troubleshooting and shutdown

- **Port already bound.** Check local listeners with `Get-NetTCPConnection -LocalPort 18080,18081,18082,18083,15672 -State Listen`. Identify the owner before changing anything. The base deployment needs 18080 and 15672. The overlay also needs 18081–18083.
- **Unhealthy service.** Inspect `docker compose -p prop -f compose.yaml -f compose.demo.yaml logs --tail 80 <service>`. Check the saved local environment, Linux-container mode, and Docker resources. PostgreSQL initialization applies only when its volume is empty.
- **Maven TLS error inside the builder.** Verify access to public Maven Central and Docker Hub. The default build uses the pinned builder's trust configuration. For an authorized local CA-only workaround, use the optional [build-secret instructions](README.md#optional-build-only-ca-trust). Keep certificate validation enabled and use trust material approved for the laptop.
- **Uncertain forecast or timeout.** Inspect the correlated plan and operation before sending another request. Preserve the broker DLQ and database history.

```powershell
docker compose -p prop -f compose.yaml -f compose.demo.yaml down
```

This stops only project `prop` and preserves its PostgreSQL and RabbitMQ volumes. Use the matching environment file and Compose files if startup used explicit overrides.
