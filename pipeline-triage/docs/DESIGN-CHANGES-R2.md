# Verdict round 2: findings and plan

Positioning: cloud-native workload on Kubernetes (k3s locally; same manifests/Terraform for EKS, GKE, AKS). In-cluster stateful services map to managed equivalents.

| Review finding | Change | Part in `codegen/tasks/verdict-4-round2.md` |
|---|---|---|
| Checked-in credentials (blocker: ci.yml, SigV4Signer, package_submission.py, smoke_test.py, test helper) | env/Secret values, runtime-built fixtures, fragment-built scanner patterns | A |
| BFF outside Maven build; not in runtime path | module in root pom, compose, k8s, ingress, smoke test | B |
| Browser-held tokens | server-side session (confidential client, Redis session, HttpOnly cookie, CSRF) | B |
| Coverage not gated | JaCoCo check >= 60% | C |
| No dynamic security / dependency gating | ZAP baseline, Trivy/dependency-check, gitleaks, CodeQL in CI | C |
| Edge hardening tests | malformed, oversized, odd-header tests | C |
| Logs not JSON | structured JSON logs with correlation, trace, tenant ids | C |
| Docs can drift | check_docs.py in CI and evidence | C |
| Shared PostgreSQL | ADR + schema-per-service and per-service roles | D |
| Deployment and code views, DB tuning | DEPLOYMENT.md, DB_TUNING.md | D |
| Event ordering/delivery, degradation | DELIVERY_SEMANTICS.md | D |
| Runbooks: recovery, rollback, backup | RUNBOOKS.md | D |
| Measurable outcomes, scope, traceability | problem statement update | D |
| Sprint plan, ADRs, as-built mapping | PLAN.md, docs/adr | D |
| Toolchain and board evidence | TOOLCHAIN.md, backlog/BOARD.md | D |
| Managed cloud service | framed as Kubernetes-native with managed mapping table | positioning |
