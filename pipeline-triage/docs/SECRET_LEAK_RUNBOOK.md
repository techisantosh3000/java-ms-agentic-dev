# Secret leak runbook

Treat a value as exposed when it appears anywhere other than its file or secret store. Never paste it into a ticket,
chat or log: refer to it by name.

1. **Detect.** A hit from `check_workflows.py`, `third_party_scan.py`, gitleaks, or a report. Note name, place, time.
2. **Rotate all.** `python scripts/secrets/triage_secrets.py rotate --all`.
   An `external` secret (Slack webhook) is revoked at the provider; write the new one into its file.
3. **Apply** where each value is accepted:
   - Local stack whose data may be discarded: `docker compose down -v`, then `powershell -File scripts/up.ps1`.
     Every database role, client and administrator is created again from the new files.
   - Data must be kept: for each database role run `ALTER ROLE <role> PASSWORD` inside `psql`, reading the file (see
     `ALTER_ROLE_SQL` in `scripts/rotate_drill.py`); change the `postgres` role the same way; set the client secrets
     through the Keycloak admin API; change the Keycloak and Grafana administrator passwords in the product; then
     restart the consumers.
   - Kubernetes: apply the same changes, then `python scripts/secrets/k8s_apply.py` and restart the workloads.
4. **Verify.** `python scripts/secrets/triage_secrets.py verify`, then `python scripts/rotate_drill.py`: it proves for
   the database role and the client secret that the old value is refused and the new one works, and runs the smoke test.
5. **Record.** Keep `docs/evidence/secrets/rotation-<date>.md` and the lines of `rotation.log` in the `.run` directory (fingerprints only).
   Add what leaked (name), how, and what changes to `docs/LESSONS.md`.
6. **Notify** the owner of the service named in `config/secrets.manifest.yaml` and whoever owns the exposed channel.

Removing a value from a file or from git history does not replace steps 2 and 3.
