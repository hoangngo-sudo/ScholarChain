# Phase 15 elasticity experiment: ECS runner scale-out and scale-in

Owner: `experiment-engineer` (manifest, load generator, collectors, results); `infra-engineer`
(`infra/terraform/autoscaling.tf`). **Every AWS-mutating step is the human's.** Agents may run the
dry run, the read-only collector and the summary.

Goal (README Phase 15 gate, narrowed by supervisor ruling 1): show **at least one scale-out and one
scale-in event** of a real service under a controlled load, with synchronized UTC metrics, preserved
raw data, and stated costs and limits.

| File | Role |
|---|---|
| `manifest.json` | the committed experiment definition: policy variables, stages, request cap, budget |
| `load_test.py` | load generator; rediscovers task IPs every 20 s (no load balancer exists) |
| `collect_metrics.py` | read-only: CloudWatch CPU/memory, scaling activities, alarms, service events |
| `summarize.py` | derives `derived/<run>/per-minute.csv` and `summary.md` from the raw files |
| `raw/<run>/` | immutable raw results, written once |

## Step 1 (human): permissions for the deploy role

Add to the `ScholarChainDeploy` inline policy, then **Reprovision** and `aws sso login --profile
scholarchain-deploy`. Application Auto Scaling creates its TargetTracking alarms itself through its
service-linked role, which the existing `CreateAwsServiceLinkedRoles` statement lets it create.

```json
{
  "Sid": "ElasticityAutoscaling",
  "Effect": "Allow",
  "Action": [
    "application-autoscaling:RegisterScalableTarget",
    "application-autoscaling:DeregisterScalableTarget",
    "application-autoscaling:PutScalingPolicy",
    "application-autoscaling:DeleteScalingPolicy",
    "application-autoscaling:Describe*",
    "application-autoscaling:TagResource",
    "application-autoscaling:ListTagsForResource"
  ],
  "Resource": "*"
},
{
  "Sid": "ElasticityReadMetrics",
  "Effect": "Allow",
  "Action": [
    "cloudwatch:GetMetricData",
    "cloudwatch:DescribeAlarms",
    "cloudwatch:DescribeAlarmHistory",
    "ecs:ListTasks",
    "ecs:DescribeTasks"
  ],
  "Resource": "*"
}
```

## Step 2 (human): plan, review, apply

Same variables as the `:5` deployment, plus the experiment switches. Expected plan: **2 to add**
(scalable target, policy), the task definition replaced (new environment variable
`SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE=3000`) and the service updated in place. Nothing stateful.

```bash
export MYIP="$(curl -s https://checkip.amazonaws.com)/32"
AWS_PROFILE=scholarchain-deploy terraform -chdir=infra/terraform plan -input=false \
  -var 'owner=Minh Ngo' -var 'account_id=183691668206' -var 'image_tag=0229f9e' \
  -var 'ecs_desired_count=1' -var 'service_runtime=aws' -var "api_token=$SCHOLARCHAIN_API_TOKEN" \
  -var "runner_ingress_cidrs=[\"$MYIP\"]" \
  -var 'runner_autoscaling_enabled=true' -var 'runner_rate_limit_per_minute=3000' \
  -target=module.ecs -target=aws_appautoscaling_target.runner -target=aws_appautoscaling_policy.runner_cpu \
  -out=/tmp/elasticity.tfplan
```

Review it, then apply that saved plan: `terraform -chdir=infra/terraform apply /tmp/elasticity.tfplan`.
Wait until the service is stable with 1 task and `/readyz` returns 200.

## Step 3 (human): run the load

```bash
python3 -I experiments/elasticity/load_test.py --manifest experiments/elasticity/manifest.json --dry-run
python3 -I experiments/elasticity/load_test.py --manifest experiments/elasticity/manifest.json
```

It takes about 42 minutes: 2 min baseline, 5 min ramp, 10 min peak, 25 min cooldown (no load), so
the scale-in alarm has time to fire. It prints `LOAD_DONE out=experiments/elasticity/raw/<run>`.

## Step 4 (agent, read-only): collect and summarize

```bash
python3 -I experiments/elasticity/collect_metrics.py --run experiments/elasticity/raw/<run>
python3 -I experiments/elasticity/summarize.py --run experiments/elasticity/raw/<run>
```

## Step 5 (human): switch autoscaling off

Plan and apply again with `runner_autoscaling_enabled=false` and `runner_rate_limit_per_minute=60`
(the same targets). This removes the target and policy and restores the default rate limit.

## Run 02: mixed load, 10 % CPU target (`manifest-02.json`)

Run 01 scaled nothing: the query path waits on Neptune, S3 Vectors and DeepSeek, and its circuit
breaker opened before CPU rose (`derived/phase15-elasticity-ecs-cpu-01-20261123T024723Z/findings.md`).
Run 02 keeps CPU target tracking but loads the CPU with graph reads (`GET /v1/graph/nodes/<id>`, a
Neptune read with no LLM call) while 2 clients keep sending real queries, so query latency is measured
before, during and after scaling.

1. Plan and apply as in step 2, with `-var 'runner_autoscaling_cpu_target=10'` and
   `-var 'runner_rate_limit_per_minute=10000'` instead of the run-01 values. Expected plan: the policy
   updated in place, the task definition replaced (new rate limit), the service updated.
2. `python3 -I experiments/elasticity/load_test.py --manifest experiments/elasticity/manifest-02.json`
   (about 40 minutes: 3 min baseline, 12 min load, 5 min cooldown, 20 min idle).
3. Agent: `collect_metrics.py` and `summarize.py` on the new raw folder.

### Failure step (Experiment F at reduced scale)

After run 02, with the service back at 1 task, the human stops that task:

```bash
aws ecs list-tasks --profile scholarchain-deploy --region us-east-2 --cluster scholarchain-dev-cluster --service-name scholarchain-dev-runner --query 'taskArns[0]' --output text
aws ecs stop-task --profile scholarchain-deploy --region us-east-2 --cluster scholarchain-dev-cluster --task <task ARN from above> --reason "Phase 15 failure step"
```

The agent records the service events, the replacement task, the time until `/readyz` is 200 again,
and the result in `experiments/elasticity/derived/failure-step-<UTC>.md`.

## Limits stated up front

- One service, at most 3 tasks of 1 vCPU / 2 GiB; one load-generating host (WSL2), so client-side
  limits cap the offered load.
- No load balancer: traffic is spread by the client over the task IPs it discovers every 20 s, so a new
  task receives traffic up to 20 s after it is RUNNING.
- CPU is the scaling signal. The query path spends much of its time waiting on Neptune, S3 Vectors and
  DeepSeek, so CPU may stay low. If the peak stage does not cross the target, that is the result and is
  reported; any rerun with a lower target is a **new** experiment id, never an edit of this one.
- EMR scaling (README Experiments A and B) is not covered: EMR was not run (Phase 13 deviation D-1).
