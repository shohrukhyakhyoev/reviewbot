# First-deploy plan (the human, 2026-12-07)

When: after E6 (retry) and E8 (breakers). Decisions and costs: `PROGRESS.md` → "Deferred / noticed" → "First-deploy plan".

## The picture: the local stack, moved onto one AWS server

```
Your laptop today                     AWS (first deploy)
┌──────────────────────┐              ┌─────────────── EC2 instance (8 GB) ───────────────┐
│ docker compose:      │              │ docker compose:                                   │
│  Postgres            │   same       │  Postgres   (data on an EBS disk)                 │
│  Kafka               │  ───────▶    │  Kafka                                            │
│  Redis               │  stack       │  Redis                                            │
│  gateway + 2 workers │              │  gateway + 2 workers   (images pulled from ECR)   │
└──────────────────────┘              │  Caddy / tunnel → HTTPS webhook from GitHub       │
                                      └───────────────────────────────────────────────────┘
                                         + IAM role · Security Group · SSM secrets · KMS · Budgets
```

## The same piece, two ways (both are AWS)

| Piece | You run it on EC2 (first deploy) | AWS runs it for you (managed) |
|---|---|---|
| Postgres | container on EC2 | RDS |
| Kafka | container on EC2 | MSK |
| Redis | container on EC2 | ElastiCache |
| K8s | k3s on the same EC2 (optional) | EKS |

On EC2, a stopped server costs only its disk. A managed service bills every hour it exists, so use one in short
sessions: create, test, destroy.

## AWS services this deploy uses

EC2 + EBS (server, disk) · VPC + Security Groups (network, only 443 open) · IAM role (no stored credentials) ·
ECR (images from GitHub Actions) · SSM Parameter Store (App PEM, webhook secret) · KMS (BYOK key encryption, E5-3) ·
CloudWatch (logs) · Budgets ($5 alert).

## Production habits to build into stage 1

- Images tagged with the git SHA, never only `latest` → rollback = redeploy the previous tag.
- Flyway migrates before new code takes traffic; a failed migration stops the deploy.
- Health checks gate the deploy: the pipeline waits for "healthy" and fails loudly otherwise.
- Redeploy sends SIGTERM → graceful shutdown (E4-4): in-flight reviews finish, offsets committed, nothing lost.
- Secrets come from SSM at start, never baked into an image or the repo; IAM role with least privilege.
- Only 443 is exposed; Kafka, Postgres and Redis are reachable only inside the host.
- Postgres backup + one practised restore (a backup you never restored is a hope, not a backup).

## Stages (one new unknown at a time)

1. **First deploy:** EC2 + compose, GitHub Actions → ECR, IAM role, Security Group, SSM, Budgets. Prove it reviews a PR.
2. **Reproducible:** turn the start/stop script into Terraform (`apply` / `destroy`).
3. **Managed, one per session, then destroy:** RDS → ElastiCache → MSK (the hardest: IAM auth, TLS, networking).
   Record each in the README: what changed in config, what broke, and why it now runs on EC2 again (cost).
4. **EKS** (E11), same pattern: run it, record it, destroy it.

Day-to-day home: the EC2 stack from stage 1, started for demos.

## Reproducibility script

One command brings the stack up on AWS from nothing; one tears it down. Start it for demos and tests, stop it
otherwise.
