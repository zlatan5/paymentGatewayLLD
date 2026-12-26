# Running the payment service on AWS

This is a plan. Nothing here is built or deployed. The code has no HTTP API and no database yet,
so steps 1 and 2 of the migration come first.

EKS is one choice. ECS on Fargate is simpler if there is no Kubernetes in the company already.

## Where it runs

![AWS runtime](aws-runtime.png)

| Piece | Job |
|---|---|
| ALB with WAF | The only way in from the internet. Handles HTTPS and blocks bad traffic |
| EKS, two zones | Runs the payment pods. One zone can fail and payments continue |
| NAT gateway | Lets private pods call Stripe. Nobody can call in through it |
| RDS PostgreSQL Multi-AZ | Transactions, and the unique constraint that stops double charges |
| MSK | Tells the order and notification services that a payment finished |
| Secrets Manager | Stripe key and database password |
| EKS Pod Identity | Gives each pod its own AWS permissions, with no stored keys |
| CloudWatch | Logs, metrics and alarms |

## How code gets there

![Deployment pipeline](aws-pipeline.png)

- **Push:** GitHub Actions builds one Docker image, tags it with the commit id, and pushes it to ECR.
- **Pull:** the deploy step only changes the tag. The EKS nodes pull that image from ECR.
- **Same image** goes to staging and then production. Only the configuration differs.
- **Roll back** by deploying the previous tag.

## Migration steps

1. **Make it a service.** Add the REST API, webhook endpoint, health checks and a real gateway client.
2. **Move state out of memory.** Add PostgreSQL, with one live payment per order enforced there.
   Pods are replaced at any time, so nothing important can stay in memory.
3. **Package it.** Write the Dockerfile. Read all settings from the environment.
4. **Create the network and platform.** VPC, subnets, EKS, RDS, MSK, written as Terraform or CloudFormation.
5. **Set up access.** Pod permissions, secrets, and OIDC login for GitHub Actions.
6. **Build the pipeline.** Deploy to staging first.
7. **Add monitoring before traffic.** Alarm on failure rate, gateway latency, and old `PENDING` payments.
8. **Copy existing data.** If there is an old database, AWS DMS can copy it and keep both in sync.
9. **Test on staging.** Gateway test mode, load test, stop a pod in the middle of a payment.
10. **Switch slowly.** Send 5% of traffic with weighted DNS or ALB rules, then 25%, 50% and 100%.
    Old and new must share one database, or one order could be paid on both sides.
11. **Switch the webhook URL**, and keep the old one working until no old payments are pending.
12. **Retire the old system** once reconciliation has been clean for a while.

## What usually goes wrong

- **Pod stopped during a payment.** Set the Kubernetes grace period longer than the slowest gateway call.
- **Too many database connections.** Each pod has its own pool, so pods x pool size must fit the RDS limit.
- **Two reconciliation jobs at once.** Set the CronJob `concurrencyPolicy` to `Forbid`.
- **Event sent but database not saved, or the reverse.** Use the outbox pattern: write the event to
  a table in the same transaction and publish it from there.

## Sources

- [EKS best practices: Pod Identity](https://docs.aws.amazon.com/eks/latest/best-practices/identity-and-access-management.html)
- [GitHub Actions with OIDC on AWS](https://aws.amazon.com/blogs/containers/automated-deployments-with-github-actions-for-amazon-ecs-express-mode/)
