# ADR-0007: Cloud-native on Kubernetes, demonstrated on k3s

**Status:** Accepted

## Context
No public cloud account is available.

## Options considered
1. Docker Compose only.
2. One cloud provider's managed services.
3. Portable Kubernetes manifests and Terraform, run on local k3s.

## Decision
Option 3: kustomize base and overlays; Terraform with the kubernetes and helm providers for the local cluster.
`infra/terraform/aws/` describes the managed AWS equivalents (RDS, ElastiCache, S3, Secrets Manager, CloudWatch) and
`k8s/overlays/aws` switches to them through configuration only ([mapping](../CLOUD_NATIVE.md#managed-service-mapping)).
They are validated (`terraform validate`) and never applied: no AWS account is used, and `plan` has not been run.

## Consequences
- Portable by design but verified on one cluster only; the AWS configuration and overlay are unproven at run time.
- Kafka and Keycloak stay in the cluster; a managed queue is future work (MSK needs a new client library).
- In-cluster stateful backends are single replicas without high availability.
- Ingress and NetworkPolicies assume Traefik and need adapting elsewhere.
