# Independent read-only review — Phase 0 seed

> Agent-authored review evidence. NOT a human ratification record.
> Reviewer: separate read-only agent context (no write tools). Same model family
> as the author (`deepseek-flash`) — shared blind spots possible; **not**
> cross-model validation.

Target: `.github/agents/factory-engineer.agent.md`
Gate: README Phase 0 work order.
Method: static inspection only; no files modified, created, or deleted.

## Verdict

**REQUEST_CHANGES** — all 14 required role properties are present in content
(13 PRESENT, 1 PARTIAL), but the seed couples unfenced `execute`/`edit` with
ownership of its own file and model auto-invocation, so its "cannot self-ratify"
and "no authority outside the control plane" guarantees are prompt-only and
unenforced at Phase 0.

## Requirement table

| # | Status | Note |
|---|---|---|
| 1 name | PRESENT | `name: factory-engineer` |
| 2 description | PRESENT | routing-grade, creates/maintains, prepares diffs, never self-ratifies |
| 3 explicit tools | PRESENT | `tools: ['read', 'search', 'edit', 'execute']` |
| 4 constitutional | PRESENT | "Every file you create or change is constitutional…" |
| 5 authority matrix first | PRESENT | requires human-ratified authority matrix |
| 6 least privilege/explicit tools | PRESENT | |
| 7 reviewers read-only | PRESENT | "No reviewer-class agent receives a mutation tool." |
| 8 separated memory | PRESENT | timeless / shared / one-run separation |
| 9 floor invariants | PRESENT | all seven sub-invariants listed |
| 10 ownership/collision/orphan audits | PRESENT | |
| 11 JSON / bash -n / exec-bit / diff | PRESENT | |
| 12 forbids outside authoring | PRESENT | |
| 13 report contract + no self-ratify | PRESENT | closing statement present |
| 14 no authority outside control plane | **PARTIAL** | declarative only; tools are repo-wide |

## Findings

- **CRITICAL — unfenced arbitrary execution (`execute`) at Phase 0.** No
  `.github/hooks/**` or settings exist yet, so terraform apply/destroy, force-push,
  destructive AWS, and secret reads are all reachable via `execute`. The seed is
  the sole bootstrapper, so this posture propagates to every Phase 1+ role.
- **MAJOR — repository-wide `edit`; scope is prompt-only (req. 14 PARTIAL).**
  "Owned artifacts (and only these)" is body text; `edit` has no path fence.
- **MAJOR — self-modification + model auto-invocation.** The agent owns
  `.github/agents/**` (its own file) with `edit`+`execute`, and
  `disable-model-invocation: false` lets the parent model trigger it without an
  explicit human work order. Anti-self-ratification is unenforced.
- **MINOR — misleading "must remain intact" phrasing.** The floor invariants do
  not exist yet; the gate read should be told they are *not yet present*.
- **MINOR — self-referential scope.** The floors meant to fence this agent live in
  an artifact the agent owns and can edit, with no external anchor.

## Minimal required changes (narrow, non-rewrite)

1. Set `disable-model-invocation: true` (constitutional authoring agent should be
   human-invoked only), or justify otherwise.
2. Either land deny-rule settings/hooks alongside the seed, or add one sentence
   stating the floor is **not yet installed** and `execute` is unfenced until
   Phase 1, so the human's gate read is fully informed.

## Limitation

Same model family as the author; not cross-model validation. Does not substitute
for a different-model or human line-by-line ratification.

## Repair round 1 + re-review — 2026-10-11

Repair applied: added `## Bootstrap limitations (Phase 0)` (floor not installed;
unfenced `execute`/`edit`), corrected the "must remain intact" phrasing, and kept
`disable-model-invocation: false` with an explicit workflow justification.

Re-review verdict: **APPROVE**.

- Both required repairs landed; no Phase 0 property weakened.
- NEW-1 (MINOR): "repository contains only this seed" overstatement → corrected
  to "this seed is the only control-plane artifact".
- NEW-2 (MINOR): "human work order" / "direct human supervision" is unenforceable
  at Phase 0 → recorded as an explicit human-gate acceptance item.
- Residual risks the human must accept: repo-wide `edit`/`execute` with
  self-modification; auto-invocation enabled; floors live in an agent-owned file.

Limitation: same model family; not cross-model validation.
