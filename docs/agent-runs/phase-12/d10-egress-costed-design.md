# D10 — costed design for the domain-filtering egress proxy (E4)

**STATUS: APPROVED 2026-11-18 by the human architect.** Both open questions answered: **Q1 — the
proxy is transient per test window**, not permanent, so D3's teardown rule applies and the monthly
standing charge does not; **Q2 — the proxy carries all egress including AWS API traffic** (ECR pulls,
CloudWatch Logs, STS, SSM), and **no VPC interface endpoints are created**. Implementation may be
authored by `infra-engineer`; **`terraform apply` remains denied to every agent** (condition C5).

Before this was a design for approval, not infrastructure.

D10 was ratified 2026-11-17 (MN) as **E4, a domain-filtering proxy**, but *conditionally*:
"conditional on a costed design within the remaining project budget, prevention of direct
internet bypass, and successful allow/deny tests." This document is that costed design. The three
conditions are addressed in §5, §6 and §7 respectively.

---

## 1. The requirement, stated exactly

The supervisor wording is "controlled egress / allow-listed endpoints", and the human recorded on
2026-11-17 that **the allow-list wording is binding**: external API access must be restricted to
explicitly approved provider domains, and unrestricted outbound HTTPS is **not** accepted as
equivalent.

Two consequences that the earlier packet got wrong and that this design must not repeat:

- A **NAT instance or NAT gateway forwards; it does not filter by domain.** Neither satisfies the
  requirement on its own.
- A **security group cannot match DNS names**, so "no inbound SG" is not an allow-list either.

Only a proxy that terminates the connection and inspects the requested host satisfies this. That is
E4, and it is the only option in the table that does.

## 2. What the network module has today

- One VPC, at least two private subnets in different AZs, `map_public_ip_on_launch = false`.
- **Gateway endpoints** for S3 and DynamoDB only.
- Private route tables with **no default route**, so nothing in the VPC can reach the internet.
- Security-group egress opened towards S3 and DynamoDB prefix lists, Neptune on 8182, and two rules
  whose own descriptions admit the truth: *"no route exists until a NAT/proxy is approved"*
  (external HTTPS, and the S3 Vectors API endpoint which has no prefix list).

So the gap is not only "the AI APIs are unreachable". **ECR image pulls, CloudWatch Logs, STS and
SSM cannot work either**, which is why the EMR and ECS modules are authored but non-functional.

## 3. The design decision that drives the cost

The naive answer is "one proxy for everything, plus VPC interface endpoints for the AWS APIs". That
is the expensive answer, and it should be rejected on cost:

- A gateway endpoint (S3, DynamoDB) is **free** — hourly and per-GB.
- An **interface** endpoint costs an hourly charge **per endpoint per Availability Zone**. Needing
  `ecr.api`, `ecr.dkr`, `logs`, `sts`, `ssm`, `ssmmessages`, `ec2messages`, `kms` and `s3vectors`
  across two AZs is on the order of a dozen-plus endpoint-AZ units running continuously. That alone
  is a strong candidate to exceed the entire `$25` cumulative ceiling.

**Therefore: one proxy carries all egress, AWS APIs included, and no interface endpoints are
created.** The proxy's allow-list names the AWS endpoints explicitly, which is *also* the stronger
security position — the filtering is in one reviewable place instead of scattered across endpoint
policies. The existing free gateway endpoints for S3 and DynamoDB stay.

## 4. Component selection

| Component | Choice | Why |
|---|---|---|
| Proxy software | Squid, deny-by-default with an explicit `dstdomain` allow-list | Mature, domain-level ACLs, no custom code to review |
| Compute | One `t4g.nano` (Arm64, Graviton) | Cheapest general-purpose; the workload is a few API calls per run |
| Placement | A **public** subnet with an IGW route, proxy SG ingress from the app SGs only on 3128 | A private-subnet proxy would need its own NAT to reach the internet, which is the cost E1 already disqualified |
| Address | One public IPv4 | Needed for the IGW path; billed, contrary to the earlier draft's "E3 is free" claim |
| Storage | 8 GB gp3 | OS plus logs |
| Access | SSM Session Manager, **not** SSH | No inbound port 22, no key material, no bastion |

Rejected: Fargate task for the proxy (needs ECR pull, which needs egress — circular);
NAT gateway as the proxy's path (E1, ~$30+/month, disqualified in D10).

## 5. Condition 1 — the cost model

All unit prices below are **VERIFY** against `us-east-2` before approval. None is treated as
established here.

| Line | Quantity | Unit price | Monthly |
|---|---|---|---|
| `t4g.nano` on-demand, `us-east-2` | 730 h | **$0.0042/h** (`USE2-BoxUsage:t4g.nano`) | **$3.07** |
| Public IPv4 address | 730 h | **$0.005/h** (`USE2-PublicIPv4:InUseAddress`) | **$3.65** |
| gp3 8 GB | 8 GB-months | **$0.08/GB-mo** (`USE2-EBS:VolumeUsage.gp3`) | **$0.64** |
| Data processed out through IGW | < 1 GB/month at this workload | **not captured — see below** | < $0.05 |
| Interface endpoints | **0** by design (§3 rejection above) | — | **$0** |
| **Total** | | | **≈ $7.36/month** |

**Verified 2026-11-18T06:43:58Z** against the AWS Price List API, account `183691668206`, role
`AWSReservedSSO_ScholarChainPlan` (read-only), called with `--region us-east-1` and
`location = "US East (Ohio)"` (= `us-east-2`). Full transcript, including the bucket-name, EMR
release and Neptune checks: `readonly-preflight-2026-11-18.md`. Raw single-line outputs:

```
USE2-BoxUsage:t4g.nano              $0.0042 per On Demand Linux t4g.nano Instance Hour     -> 0.0042000000 USD per Hrs
USE2-EBS:VolumeUsage.gp3            $0.08 per GB-month gp3 provisioned storage          -> 0.0800000000 USD per GB-Mo
USE2-PublicIPv4:InUseAddress        $0.005 per In-use public IPv4 address per hour       -> 0.0050000000 USD per Hrs
```

Also observed and not used: `USE2-PublicIPv4:IdleAddress` is the **same** $0.005/h, so an
unattached address still bills — relevant to teardown; `USE2-PublicIPv4:ContiguousBlock` is
$0.008/h and does not apply.

**Data-transfer-out was not captured.** Two queries for `productFamily = "Data Transfer"` in
`us-east-2` returned no outbound rows, so the rate is still unverified rather than assumed. At this
workload it is bounded to cents: the proxy carries a few hundred MB of API traffic per window. It
must be verified before the proxy runs continuously, and it is the one line that could grow if the
allow-listed traffic ever becomes bulk rather than API calls.

**Total is ≈ $7.36/month if left running continuously**, down from the previously estimated
"$7–$9". That is inside the `$25` ceiling in isolation but is a *recurring* line against a
**cumulative** ceiling that D3 states covers AWS, Voyage and DeepSeek before credits — and Neptune
and EMR already consume it in test windows.

**Recommendation: make the proxy transient, not permanent.** Create it at the start of a test window
and destroy it in the same session, exactly as D4 and D9 already require for Neptune and EMR. D3's
teardown rule then applies to it unchanged, and the monthly cost becomes a few cents per window
instead of a standing charge. If the human prefers a standing proxy for convenience, that is a
deliberate acceptance of the recurring line and must be recorded as such.

### Commands to fill the VERIFY cells (read-only)

These need only the `ScholarChainPlan` read-only SSO role; the Price List API is a read operation and
requires the `pricing:GetProducts` action (VERIFY it is in the role's policy). The endpoint is the
global one and must be called with `--region us-east-1`; the `location` filter is what selects
`us-east-2` ("US East (Ohio)").

**No `jq`.** `jq` is not installed on this host (only `aws` CLI 2.39.6 and `python3`), and an earlier
version of this section piped `aws` into `jq`, which failed and took the `aws` output with it via a
broken pipe. These use `python3`, which is present.

```bash
# 1. t4g.nano, Linux, shared tenancy, no preinstalled software, on-demand, in us-east-2.
aws pricing get-products --service-code AmazonEC2 --region us-east-1 --output json \
  --filters "Type=TERM_MATCH,Field=instanceType,Value=t4g.nano" \
            "Type=TERM_MATCH,Field=location,Value=US East (Ohio)" \
            "Type=TERM_MATCH,Field=operatingSystem,Value=Linux" \
            "Type=TERM_MATCH,Field=tenancy,Value=Shared" \
            "Type=TERM_MATCH,Field=capacitystatus,Value=Used" \
            "Type=TERM_MATCH,Field=preInstalledSw,Value=NA" \
| python3 -c 'import json,sys
d=json.load(sys.stdin)
if not d.get("PriceList"): sys.exit("no products matched; loosen one filter and retry")
for raw in d["PriceList"]:
    p=json.loads(raw)
    for t in p["terms"].values():
        for o in t.values():
            for v in o["priceDimensions"].values():
                print(v["description"], "->", v["pricePerUnit"]["USD"], "USD per", v["unit"])'

# 2. gp3 per-GB-month storage price in us-east-2.
aws pricing get-products --service-code AmazonEC2 --region us-east-1 --output json \
  --filters "Type=TERM_MATCH,Field=location,Value=US East (Ohio)" \
            "Type=TERM_MATCH,Field=productFamily,Value=Storage" \
            "Type=TERM_MATCH,Field=volumeApiName,Value=gp3" \
| python3 -c 'import json,sys
d=json.load(sys.stdin)
for raw in d.get("PriceList",[]):
    p=json.loads(raw)
    for t in p["terms"].values():
        for o in t.values():
            for v in o["priceDimensions"].values():
                print(v["description"], "->", v["pricePerUnit"]["USD"], "USD per", v["unit"])'

# 3. Public IPv4 address charge in us-east-2 (the line the earlier draft wrongly called "$0").
aws pricing get-products --service-code AmazonVPC --region us-east-1 --output json \
  --filters "Type=TERM_MATCH,Field=location,Value=US East (Ohio)" \
| python3 -c 'import json,sys
d=json.load(sys.stdin)
for raw in d.get("PriceList",[]):
    p=json.loads(raw); a=p.get("product",{}).get("attributes",{})
    if "IPv4" not in json.dumps(a): continue
    for t in p["terms"].values():
        for o in t.values():
            for v in o["priceDimensions"].values():
                print(a.get("usagetype"), "|", v["description"], "->",
                      v["pricePerUnit"]["USD"], "USD per", v["unit"])'
```

If a query returns an empty `PriceList`, loosen exactly one filter at a time and re-run — do not
conclude the price is absent. Record the raw JSON output, the filter set, the region and a UTC
timestamp as the price evidence; a remembered number is not evidence.

## 6. Condition 2 — prevention of direct internet bypass

The allow-list is worthless if traffic can go around it. Requirements:

1. The proxy is the **only** route to a default route: exactly one default route exists, in the
   proxy's public subnet. Private subnet route tables keep **no** default route.
2. Application security groups keep **no** egress rule to `0.0.0.0/0`. Their only HTTPS egress is to
   the proxy's security group on 3128.
3. The proxy's own egress SG permits 443 to `0.0.0.0/0` at the **network** layer — internet-wide
   routing is unavoidable — and the **filtering happens in Squid's ACLs**, which is why the ACL file
   must be Terraform-managed, reviewed, and not editable at runtime without a diff.
4. No second path: no NAT gateway, no NAT instance, no IGW attachment on any other subnet, no VPC
   peering that reaches the internet.
5. Deny-by-default: Squid config starts from `http_access deny all` with only the named domains
   allowed. An accidental open proxy would be worse than no proxy, so the SG must not accept 3128
   from the VPC CIDR — only from the specific application SGs.

## 7. Condition 3 — allow/deny test plan

The proxy is not "working" because a request succeeded. Both halves must be demonstrated and
recorded:

| # | Test | Expected |
|---|---|---|
| T1 | `curl https://api.voyageai.com/` from the runner | reaches Voyage through the proxy; recorded status |
| T2 | `curl https://api.deepseek.com/` from the runner | reaches DeepSeek through the proxy |
| T3 | `curl https://example.com/` from the runner | **denied by the proxy** — this is the test that proves filtering, and it is the one most likely to be skipped |
| T4 | `curl https://api.voyageai.com/` from the runner with the proxy env cleared | **no route / times out** — proves there is no bypass path |
| T5 | `curl` to `example.com` from a subnet with no proxy route | **no route** |
| T6 | ECR image pull on Fargate | succeeds, proving AWS API egress also flows through the allow-list |
| T7 | Squid access log inspection | shows the requested host for each attempt |

Record the exact commands, raw output, UTC timestamps and the region for T1–T7. A test that only
shows T1–T2 is not evidence that filtering works.

### Initial allow-list (to be reviewed, not assumed complete)

External providers: `api.voyageai.com`, `api.deepseek.com`.
AWS endpoints the runtime genuinely needs: `*.dkr.ecr.us-east-2.amazonaws.com`,
`api.ecr.us-east-2.amazonaws.com`, `*.s3vectors.us-east-2.amazonaws.com` (verify the exact hostname),
`logs.us-east-2.amazonaws.com`, `sts.us-east-2.amazonaws.com`, `ssm.us-east-2.amazonaws.com`,
`ssmmessages.us-east-2.amazonaws.com`, `ec2messages.us-east-2.amazonaws.com`,
`kms.us-east-2.amazonaws.com`, plus the EMR control-plane hostnames if EMR must bootstrap over it.

**Open question for the human:** whether the allow-list should name AWS service domains at all, or
whether the AWS APIs should instead get free/few endpoints and the proxy be restricted to the two
external providers only. The second is a smaller allow-list but reintroduces the interface-endpoint
cost rejected in §3.

## 8. What implementing this touches

`modules/network` gains: a public subnet (or a second IGW attachment), the IGW and its route table,
the proxy instance with an IAM instance profile for SSM, the proxy SG, the Terraform-managed Squid
config, and the tightened egress rules on the application SGs. Estimated 8–12 new resources.

Because this changes security-group egress, item 3 (IAM) and item 12 (observability) may need
matching changes, and the VPC shape change means every module that consumes subnet ids should be
re-validated.

## 9. What this document does and does not do

- It does **not** approve spend. Approval is the human's, and the VERIFY cells must be filled first.
- It does **not** create anything. No agent may apply it, and `terraform apply` remains denied.
- It does **not** certify EMR. The proxy makes EMR *able* to bootstrap; D9's Scala 2.12.18
  compatibility smoke test is still required before any EMR claim.
- It supersedes the "E2 if the wording is binding" proposal in the earlier packet, which was wrong
  for the reason recorded in §1.
