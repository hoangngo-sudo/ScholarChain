# Phase 17 human gate

> Prepared by the orchestrator on 2026-11-25 from the Phase 17 evidence. **The decision, date and
> initials below are the human's to fill.** No agent may author them. Lines marked "pending human"
> become met only by your own action and record.

## Evidence

| README Phase 17 final-gate line | Status | Where |
|---|---|---|
| `sbt clean check` succeeds from a clean checkout | met | fresh clone of `6878a13`, exit 0, 1,995 tests, 0 failed, 23 skipped, 2026-11-25T04:42:09Z (`17-B-evidence/sbt-summaries.txt`, `17-B-evidence/17B-fresh-clone-head.txt`, `17-B-orchestrator-verification.md`) |
| Terraform validates and the archived plan matches the deployed environment or documented final state | met, with a recorded limitation | `fmt -check` and `validate` exit 0 (`17-B-evidence/`); last applied saved plan `repair-02c.tfplan` SHA-256 `d3c12e2e…5bb9b92` replaces the task definition with image `373c522`, which is the running `:14` (`release-manifest.json` `terraform_plan`). Plan files stay on your machine (they embed the API token). Phase 14 applies had no recorded plan checksums (phase-14 deviation 1). After cleanup, the documented final state is the cleanup record. |
| README commands have been replayed | met for local and query commands; deploy and plan commands not replayed in Phase 17 | local, read-only commands replayed (`17-A-orchestrator-verification.md`; `package-image.sh --help` archived by 17-A-R1); the token-bearing health, smoke, query, evidence and explain commands replayed by you in the demo run (`demo-evidence/`); the cleanup commands run by you (`cleanup-record.md`); image build, push, `terraform plan` and deploy were last run in Phases 14-16 and not replayed |
| The bounded pipeline can be rerun | met | `p17-dblp2000-002`, all stages rc 0, Hadoop counters and file set identical to `p15-dblp2000-002` (`17-B-evidence/p17-dblp2000-002-run-summary.txt`, `17B-compare-002.txt`); reruns are not byte-identical because of run-scoped provenance (stated limitation) |
| Query and evidence examples work | met (human demo) | demo video https://youtu.be/5EVMVBh2nho, recorded by you on 2026-11-29 against task definition `:14`. Saved responses: `demo-evidence/` (README, 11 files, `SHA256SUMS`). Orchestrator check of them: smoke test PASS (8/8, 2026-11-29T01:57:57Z); Pileggi coauthors verified (11 claims); one evidence record fetched; Schlichtmann-to-Pileggi path answered, the verifier removed one claim with a wrong hop count (unverified); top-5 ranking verified; injection refused; Alan Turing (unknown) and Martin D. F. Wong (two identities) abstained; the Ziran Zhu semantic question abstained (the model wrote no verifiable claims; the same question verified on 2026-11-26 and in eval-003) |
| Final reviewer returns APPROVE | met | Order 17-C-R1, fourth cycle, APPROVE (`docs/agent-runs/phase-17/reports/17-C-code-reviewer.md`); same model family, not cross-model validation |
| Cleanup script has been rehearsed in a safe environment | met, with recorded gaps | rehearsal by you, exit 2, nothing destroyed (`cleanup-rehearsal.txt`); then the confirmed cleanup, exit 0, 6 resources destroyed (`cleanup-confirmed.txt`); the egress proxy the script missed was then terminated (`cleanup-egress-proxy.txt`). After-state check, retained resources and five script gaps (owner `infra-engineer`, not repaired): `cleanup-record.md` |
| Release manifest is complete | met | `release-manifest.json`; image digest `sha256:27e059a4…c726a3f9` read from ECR on 2026-11-25 and equal to the running container's digest (task definition `:14`, rollout COMPLETED) |

## Deviations and open items

- Specialists ran in VS Code Copilot (`deepseek-flash`); Claude Code was the orchestrator. The Copilot
  orchestrator launched 17-B step 4 itself and ran review cycles 3 and 4 without a new order from this
  session; both are disclosed in `reports/`.
- Order 17-A-R1 said an out-of-range graph depth returns 400; the code returns 422
  UNSUPPORTED_CONSTRAINT. The docs follow the code.
- Known limitations added in Phase 17: runs are not byte-identical (run-scoped provenance);
  `scripts/reproduce/run-local-pipeline.sh` mishandles relative paths (owner `infra-engineer`, not
  repaired; use absolute paths).
- Instructor approvals: `instructor-approval.md` (signed by you; Microsoft Teams).
- Not implemented (stated in the README and the final report): EMR runs, OpenSearch, the SQS embedding
  worker, community and topic vector indexes, query-type embeddings, vector-only retrieval.
- Costs after cleanup, read 2026-11-29: about USD 15.47 in total (AWS USD 14.52, DeepSeek CNY 6.67, Voyage USD 0.0214) against the USD 25 ceiling (`cost-record.md`); billing lags, and Neptune does not appear in the AWS breakdown.

## Your remaining steps, in order

1. Done 2026-11-25: SSO login; the orchestrator filled the image digest.
2. Done 2026-11-29: demo video recorded and uploaded (https://youtu.be/5EVMVBh2nho); the README link
   follows from Order 17-A-R4.
3. Optional: the temporary demo ingress rule (port 8080 from one /32 host) is still on the runner security group, but nothing is attached to it after cleanup, so nothing is reachable (`cleanup-record.md`). Removing it is the step in `HANDOFF.md` section 3.4.
4. Done 2026-11-29: cleanup rehearsal, confirmed cleanup and egress-proxy removal (`cleanup-record.md`).
5. Sign below, commit, push, tag `v1.0.0`, rerun the course self-check.

Delivered commit: to be filled by the orchestrator after the Phase 17 commit (`commit.txt`).

## Decision (human fills)

- Decision (ACCEPTED or REJECTED): ACCEPTED
- Accepted commit hash: 8657e81086f853a6d63b409a6ce56f3c3f5d6633
- Deviations and open items above acknowledged (yes/no): yes
- Date: 11/25/26
- Initials: MN
