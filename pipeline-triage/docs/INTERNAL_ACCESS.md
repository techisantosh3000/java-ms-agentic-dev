# Internal-only access

Callers reach the platform through the API gateway (machines, REST) or the frontend and BFF (browser). Domain services,
databases and the broker are not meant to be reachable from outside.

These rules are checked by reading the files. No run recorded in this repository demonstrates a refused connection.

## Kubernetes: NetworkPolicy

Manifests: [networkpolicy.yaml](../k8s/base/networkpolicy.yaml), [networkpolicy-ui.yaml](../k8s/base/networkpolicy-ui.yaml);
AWS egress additions in [networkpolicy-aws.yaml](../k8s/overlays/aws/networkpolicy-aws.yaml). The platform uses one
namespace per environment, and `default-deny` (`podSelector: {}`, ingress and egress) covers all of it.

| Target pods | Accepts traffic from | Ports |
|---|---|---|
| ingestion, incident, diagnosis, remediation, notification | api-gateway, bff, prometheus | 8081-8085 |
| api-gateway | ingress controller (Traefik), bff, prometheus | 8080 |
| bff | ingress controller, frontend, prometheus | 8086 |
| frontend | ingress controller | 8087 |
| postgres | services that own a database, and the backup job | 5432 |
| kafka | the five services and the broker itself | 9092, 9093 |
| redis | ingestion, diagnosis, api-gateway, bff | 6379 |

Notes:

- The BFF calls the platform only through the gateway (`GatewayClient`). Its entry on the service ports is permitted by
  the requirement "gateway and BFF" and is not used by the code today; removing it would tighten the rule.
- The `prometheus` entry matches pods labelled `app.kubernetes.io/name: prometheus` in the same namespace, as installed
  by `infra/terraform/modules/observability`.
- `keycloak`, `jaeger` and the S3 API emulator also accept the ingress controller, for sign-in, the trace UI and object
  downloads on the local cluster.
- Policies take effect only when the cluster's network plugin enforces them.

## Docker Compose

[docker-compose.yml](../docker-compose.yml) uses three networks:

| Network | Members | Purpose |
|---|---|---|
| `backend` (not Docker-internal) | services, data stores, and the edge containers that call them | not reachable from outside because no database, Kafka, Redis or business service publishes a port |
| `edge` | containers that publish a port | loopback ports on `127.0.0.1` |
| `egress` | diagnosis, remediation, notification | outbound calls (Slack, a real orchestrator, LLM or object store); no ports |

Without a host port: the five domain services, PostgreSQL, Kafka and Redis.

With a loopback port, and why:

| Container | Port | Reason |
|---|---|---|
| api-gateway, bff, frontend | 8080, 8086, 8087 | the entry points |
| keycloak | 8180 | the browser and the smoke test sign in there |
| s3-emulator | 4566 | `scripts/provision_object_store.py` creates the bucket from the host; presigned downloads |
| jaeger, prometheus, grafana | 16686, 9090, 3000 | operator tools; `scripts/check_targets.py` and `check_traces.py` read them |

## Checks

- Static test: [test_internal_access.py](../codegen/tests/test_internal_access.py) parses the manifests and the Compose
  file and asserts the rules above.
- Gate: `python scripts/check_verdict10.py`.
- Manifest rendering in CI: the `manifests` job of [ci.yml](../.github/workflows/ci.yml).
- Application layer, independent of the network: every service requires a valid token except health and metrics
  (`*SecurityTest` per module).

Secrets used by these components are supplied at run time only: [SECRETS.md](SECRETS.md).


## Compose vs Kubernetes

In Compose the `backend` network is **not** `internal: true`: Rancher Desktop's port forwarding to Windows did not work for containers on an internal network. Services are unreachable from outside because they publish no port; only gateway, bff, frontend, keycloak, prometheus, grafana, jaeger and the S3 emulator publish, all on 127.0.0.1. The strict internal-only guarantee is enforced by the Kubernetes NetworkPolicies.
