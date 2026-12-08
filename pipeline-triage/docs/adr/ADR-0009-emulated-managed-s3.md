# ADR-0009: Emulated managed S3 for the log archive

- Status: accepted (2026-12-01)

## Context
One managed-service path should be shown from Terraform to application code without a cloud account or spend, on a
machine with little free disk. The previous stand-in, self-run MinIO, is not provisioned by the AWS Terraform.

## Decision
Replace MinIO and its bucket job with one AWS API emulator, `localstack/localstack:4.14` (pinned, no auth token),
serving S3, IAM, KMS and STS. The unchanged-for-AWS `object-store` module provisions the bucket; the diagnosis
adapter reaches it through `AWS_ENDPOINT_URL_S3`. An empty value targets real AWS S3.

## Alternatives
| Option | Why not |
|---|---|
| Floci (account-free AWS emulator, first choice) | Its README could not be read during this change (web access was not permitted), so no image and tag could be verified |
| LocalStack current releases | Need an account and auth token since March 2026; `4.14` is taken as the last auth-free tag (existence checked with `docker manifest inspect`) |
| Keep MinIO | Upstream images moved or are no longer pullable from Docker Hub here; the `bitnamilegacy` copies are frozen; no Terraform path |
| Real AWS free tier | Needs an account, a payment method and credentials; risk of cost; not available to this project |

## Consequences
- This is an emulator: IAM, bucket policy, KMS and presigned-signature enforcement are not proven.
- `4.14` receives no further updates, so it is for local use only. No data survives a restart.
- Switch to Floci later only after verifying its image; the endpoint is the only application setting involved.
