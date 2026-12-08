---
name: k8s-local-deploy
description: Deploy, check or remove the platform on Rancher Desktop's local Kubernetes (k3s). Use for Milestone 5 deployment, rollout problems or the Kubernetes demo.
---
# Local Kubernetes deploy (Rancher Desktop k3s)

1. `kubectl config current-context` must be `rancher-desktop`; Kubernetes must be enabled in Rancher Desktop with the dockerd (moby) engine.
2. Deploy: `powershell -File scripts/deploy-local.ps1` (package → docker build `triage/<svc>:local` → `terraform apply` (namespace, quotas, secrets) → `kubectl apply -k k8s/overlays/local` → rollout status → smoke test).
3. Diagnose: `kubectl -n triage get pods`; for a failing pod `kubectl -n triage describe pod <p>` (look at Events) and `kubectl -n triage logs <p> --tail 80`. Typical causes: OOMKilled (raise the limit in k8s/base), ImagePullBackOff (image not built locally / wrong tag), CrashLoop on DB/Kafka not ready (check StatefulSets first).
4. URLs: http://triage.localhost (gateway), http://auth.localhost (Keycloak), http://jaeger.localhost.
5. Remove: `powershell -File scripts/undeploy-local.ps1` (keeps PVCs; `-Purge` deletes data, ask first). Never run `terraform destroy` or delete the namespace without asking.
