# Secret scan evidence

Generated 2026-12-05 by `scripts/secret_scan_evidence.py` over the files that go into the submission.

Rules: quoted and bare `name = literal` for password/secret/token/key/bearer/jwt names, `${VAR:-literal}` defaults, env lookups with literal defaults, Terraform variable defaults, bearer and Authorization literals, JWTs, long token-like strings, and cloud key formats.

Result: **CLEAN - 0 literals**

Second scanner: not installed (optional; the built-in rules above are the evidence)

Runtime secrets come only from environment variables, Kubernetes Secrets and Terraform sensitive/random values (see docs/SECRETS.md).
