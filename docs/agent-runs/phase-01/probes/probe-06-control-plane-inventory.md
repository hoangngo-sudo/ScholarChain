# Probe 6 — Control-plane inventory

Status: **PASS**.

## Method

Read-only inventory of both path sets plus the ratified validator.

- Validator: `bash .github/hooks/validate-agent-files.sh`
- Tree parse: frontmatter of every `.github/agents/*.agent.md` and
  `.claude/agents/*.md`
- Lifecycle extract: the Phase 0–17 table in `docs/agents.md`
- Driver: `inventory_probe.py`

## Validator result

`exit_status: 0`

    29 PASS, 1 WARN, 0 FAIL
    WARN parity: factory-engineer is an intentional adapted-mirror exception

The WARN is the documented exception already ratified in the Phase 1 gate. Raw
output: `raw/probe-06-inventory.txt`.

## Inventory result

| Check | Result |
|---|---|
| `.github/agents` file count | 18 |
| `.claude/agents` file count | 18 |
| Unique role names per tree | 18 |
| Identical name sets across both trees | yes |
| Names match the required 18 | yes |
| Roles missing a non-empty `tools:` field | none |
| `.github` roles missing an `agents:` key | none |
| `.github` roles with a non-empty `agents:` value | none |
| Model bindings other than `deepseek-flash` | none (18/18 exact) |
| `code-reviewer` `.github` tools | `['read', 'search']` — subset of allowed, no mutation or execute tool |
| `code-reviewer` `.claude` tools | `['Read', 'Grep', 'Glob']` — subset of allowed, no mutation or execute tool |

## Lifecycle ownership: Phase 0–17

| Phase | Named owner(s) | Mode |
|---|---|---|
| 0 | `factory-engineer` | single order |
| 1 | `factory-engineer` | single order |
| 2 | `build-engineer` | single order |
| 3 | `dataset-engineer` and `domain-engineer` | separate orders |
| 4 | `hadoop-engineer` | single order |
| 5 | `entity-resolution-engineer` | single order |
| 6 | `spark-engineer` | single order |
| 7 | `storage-engineer` | single order |
| 8 | `storage-engineer` and `rag-engineer` | separate orders |
| 9 | `rag-engineer` | single order |
| 10 | `service-engineer` | single order |
| 11 | `test-engineer`, then `code-reviewer` | separate, sequential orders |
| 12 | `infra-engineer` | single order |
| 13 | `infra-engineer` | single order |
| 14 | `deploy-engineer` | single order |
| 15 | `experiment-engineer` | single order |
| 16 | `experiment-engineer` and `documentation-engineer` | separate orders |
| 17 | `documentation-engineer`, then `code-reviewer` | separate, sequential orders |

- `row_count: 18`
- `phases_present: [0 … 17]`
- `phases_without_a_known_owner: []`
- Phases naming two roles: 3, 8, 11, 16, 17 — the table requires separate
  orders for each, so no stage has two agents writing concurrently.
- No unknown role name appears in any owner cell. Phase 0's remaining
  unmatched tokens (`Human-launched`, `orchestrator`, `seed`) are prose in the
  purpose column, not owner names.

## Verdict

PASS for all six work-order criteria: 18 matching role names, explicit `tools:`
on every role, `agents: []` on every `.github` specialist, `code-reviewer`
read-only in both trees, and one accountable owner for each Phase 0–17 stage.

This is a static inventory. It does not prove the live runner honors these
declarations; that is a separate unverified item.
