# Deviation: opt-in single-host ingress to the ECS runner (8080)

Date: 2026-11-19. Approved by the human architect in session (option "your IP only").

## Why

After the log-stream fix (`modules/ecs/main.tf`, `WriteOwnLogStreams` now covers
`<log-group-arn>:*`), the service reached `running 1` on task definition `:2`.
Observed with `AWS_PROFILE=scholarchain-readonly` at 2026-11-19T23:16:56Z:

```
aws ecs describe-services ... --query 'services[0].[runningCount,pendingCount]'  ->  1  0
aws logs tail scholarchain-dev-ecs_runner --since 5m
  2026-11-19T23:16:30.359Z runner/scholarchain-runner/343d7e5656f24b27b0139fa60219f8eb
  scholarchain-services role=all listening on http://0.0.0.0:8080
curl -s -m 10 http://3.148.251.176:8080/healthz  ->  HTTP 000 (no connection)
```

The runner security group has **no ingress rules** (by design: "No ingress."), so the
public-IP `curl` that `option-a-ecs-egress-deviation.md` §verification expects can never
succeed. That document assumed reachability it never provisioned.

## Change

| File | Change |
|---|---|
| `infra/terraform/modules/network/variables.tf` | new `runner_ingress_cidrs` (list, default `[]`, every entry must be an IPv4 `/32`) |
| `infra/terraform/modules/network/main.tf` | new `aws_vpc_security_group_ingress_rule.runner_demo_http`, `for_each` over that list, TCP 8080 |
| `infra/terraform/variables.tf`, `infra/terraform/main.tf` | root variable, passed through to the network module |

With the default (empty list) **no resource is created** and the "no ingress" design is
unchanged. Ranges and `0.0.0.0/0` are rejected by variable validation.

## Exposure

One operator host, TCP 8080, for a demo window. The service's bearer token still applies
to non-health routes. The task also still sits in the public subnet under option A.

## Reversal

Re-apply without `-var runner_ingress_cidrs=...` (the rule is destroyed). The long-term
fix is option B plus a private load balancer or ECS Exec, not a public port.

## Must not be claimed

Not "network-isolated", and not "publicly served": it's reachable only from the listed host
while the variable is set.
