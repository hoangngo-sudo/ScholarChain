# Phase 16 agent report

STATUS: COMPLETE

OWNER: experiment-engineer, code-reviewer, documentation-engineer, storage-engineer, rag-engineer, infra-engineer

Notes on roles: Orders 16-A (evaluation), 16-B (label review) and 16-C (`docs/evaluation.md`) ran in the
VS Code Copilot runtime, where the bound model `deepseek-flash` resolves (`reports/16A-experiment-engineer-blocked.md`).
The Neptune repair (storage-engineer, rag-engineer, infra-engineer artifacts) was done by the Claude Code
orchestrator session under a human-approved exception (`reports/16-repair-01-neptune-endpoint.md`). The
human ran every image push, every infrastructure change and every live probe that needed the API token.

WORK ORDER: `docs/agent-runs/phase-16/prompt.md` (Orders 16-A, 16-B, 16-C), the assignment's Phase 16
reduced as in `HANDOFF.md`.

FILES CREATED:
- `docs/evaluation.md`
- `experiments/evaluation/README.md`
- `experiments/evaluation/RUN-REPORT.md`
- `experiments/evaluation/benchmark-v1.json`
- `experiments/evaluation/build_benchmark.py`
- `experiments/evaluation/derive/entity_resolution.py`
- `experiments/evaluation/derive/factory_metrics.py`
- `experiments/evaluation/derive/graph_correctness.py`
- `experiments/evaluation/derive/performance.py`
- `experiments/evaluation/derive/reproducibility.py`
- `experiments/evaluation/derived/phase16-eval-001/METHODS.json`
- `experiments/evaluation/derived/phase16-eval-001/abstention.csv`
- `experiments/evaluation/derived/phase16-eval-001/answers.csv`
- `experiments/evaluation/derived/phase16-eval-001/entity-resolution-export.csv`
- `experiments/evaluation/derived/phase16-eval-001/entity-resolution.csv`
- `experiments/evaluation/derived/phase16-eval-001/factory-events.csv`
- `experiments/evaluation/derived/phase16-eval-001/factory-review-findings.csv`
- `experiments/evaluation/derived/phase16-eval-001/factory-summary.json`
- `experiments/evaluation/derived/phase16-eval-001/graph-correctness.csv`
- `experiments/evaluation/derived/phase16-eval-001/graph-provenance-sample.csv`
- `experiments/evaluation/derived/phase16-eval-001/graph-spark-report.csv`
- `experiments/evaluation/derived/phase16-eval-001/performance-measures.csv`
- `experiments/evaluation/derived/phase16-eval-001/performance-runs.csv`
- `experiments/evaluation/derived/phase16-eval-001/performance-stages.csv`
- `experiments/evaluation/derived/phase16-eval-001/raw-checksums.txt`
- `experiments/evaluation/derived/phase16-eval-001/reproducibility.json`
- `experiments/evaluation/derived/phase16-eval-001/retrieval.csv`
- `experiments/evaluation/derived/phase16-eval-001/runtime-failures.csv`
- `experiments/evaluation/derived/phase16-eval-001/summary.json`
- `experiments/evaluation/derived/phase16-eval-002/METHODS.json`
- `experiments/evaluation/derived/phase16-eval-002/abstention.csv`
- `experiments/evaluation/derived/phase16-eval-002/answers.csv`
- `experiments/evaluation/derived/phase16-eval-002/entity-resolution-export.csv`
- `experiments/evaluation/derived/phase16-eval-002/entity-resolution.csv`
- `experiments/evaluation/derived/phase16-eval-002/factory-events.csv`
- `experiments/evaluation/derived/phase16-eval-002/factory-review-findings.csv`
- `experiments/evaluation/derived/phase16-eval-002/factory-summary.json`
- `experiments/evaluation/derived/phase16-eval-002/graph-correctness.csv`
- `experiments/evaluation/derived/phase16-eval-002/graph-provenance-sample.csv`
- `experiments/evaluation/derived/phase16-eval-002/graph-spark-report.csv`
- `experiments/evaluation/derived/phase16-eval-002/performance-measures.csv`
- `experiments/evaluation/derived/phase16-eval-002/performance-runs.csv`
- `experiments/evaluation/derived/phase16-eval-002/performance-stages.csv`
- `experiments/evaluation/derived/phase16-eval-002/raw-checksums.txt`
- `experiments/evaluation/derived/phase16-eval-002/reproducibility.json`
- `experiments/evaluation/derived/phase16-eval-002/retrieval.csv`
- `experiments/evaluation/derived/phase16-eval-002/runtime-failures.csv`
- `experiments/evaluation/derived/phase16-eval-002/summary.json`
- `experiments/evaluation/freeze_raw.sh`
- `experiments/evaluation/manifest.json`
- `experiments/evaluation/raw/phase16-eval-001/Q01-evidence-ev-03b0bc4adaf19fa9.json`
- `experiments/evaluation/raw/phase16-eval-001/Q01-evidence-ev-50c3e647983174a6.json`
- `experiments/evaluation/raw/phase16-eval-001/Q01-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q01-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q02-evidence-ev-9c2bccc61843f347.json`
- `experiments/evaluation/raw/phase16-eval-001/Q02-evidence-ev-eea6c6d33b60fe08.json`
- `experiments/evaluation/raw/phase16-eval-001/Q02-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q02-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q03-evidence-ev-178b929f3f561070.json`
- `experiments/evaluation/raw/phase16-eval-001/Q03-evidence-ev-ce9ed6f7abd81351.json`
- `experiments/evaluation/raw/phase16-eval-001/Q03-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q03-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q04-evidence-ev-48868ddb8545ab9b.json`
- `experiments/evaluation/raw/phase16-eval-001/Q04-evidence-ev-bddc1b351ece2779.json`
- `experiments/evaluation/raw/phase16-eval-001/Q04-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q04-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q05-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q05-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q06-evidence-ev-24cec0d180ff3c43.json`
- `experiments/evaluation/raw/phase16-eval-001/Q06-evidence-ev-2e719852ac3566a2.json`
- `experiments/evaluation/raw/phase16-eval-001/Q06-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q06-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q07-evidence-ev-1f94fdebb3d84694.json`
- `experiments/evaluation/raw/phase16-eval-001/Q07-evidence-ev-6d21f7e3412a449a.json`
- `experiments/evaluation/raw/phase16-eval-001/Q07-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q07-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q08-evidence-ev-1ca91060d2aaa05c.json`
- `experiments/evaluation/raw/phase16-eval-001/Q08-evidence-ev-e4f6b7e45a8f97ec.json`
- `experiments/evaluation/raw/phase16-eval-001/Q08-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q08-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q09-evidence-ev-6369b32102b73327.json`
- `experiments/evaluation/raw/phase16-eval-001/Q09-evidence-ev-7d97943bd98c2535.json`
- `experiments/evaluation/raw/phase16-eval-001/Q09-evidence-ev-c801a0d7ed4266cb.json`
- `experiments/evaluation/raw/phase16-eval-001/Q09-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q09-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q10-evidence-ev-3105159ea11444f4.json`
- `experiments/evaluation/raw/phase16-eval-001/Q10-evidence-ev-b64e441b75024f02.json`
- `experiments/evaluation/raw/phase16-eval-001/Q10-evidence-ev-ff8524c00356357b.json`
- `experiments/evaluation/raw/phase16-eval-001/Q10-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q10-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q11-evidence-ev-31c09c7dfdfb8315.json`
- `experiments/evaluation/raw/phase16-eval-001/Q11-evidence-ev-4fa3048a62db6d54.json`
- `experiments/evaluation/raw/phase16-eval-001/Q11-evidence-ev-82466ccd7e46cd4e.json`
- `experiments/evaluation/raw/phase16-eval-001/Q11-evidence-ev-b7d6f77e85077f14.json`
- `experiments/evaluation/raw/phase16-eval-001/Q11-evidence-ev-f7f096eb21baf2cf.json`
- `experiments/evaluation/raw/phase16-eval-001/Q11-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q11-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q12-evidence-ev-08ccb2598c7f4f69.json`
- `experiments/evaluation/raw/phase16-eval-001/Q12-evidence-ev-40300c012c4b8a77.json`
- `experiments/evaluation/raw/phase16-eval-001/Q12-evidence-ev-cd28ede26fe6a018.json`
- `experiments/evaluation/raw/phase16-eval-001/Q12-evidence-ev-ce9ecb283fd6f250.json`
- `experiments/evaluation/raw/phase16-eval-001/Q12-evidence-ev-ede7b6834a3874e3.json`
- `experiments/evaluation/raw/phase16-eval-001/Q12-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q12-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q13-evidence-ev-2ec7657cf023cfb8.json`
- `experiments/evaluation/raw/phase16-eval-001/Q13-evidence-ev-a4512d391d44c728.json`
- `experiments/evaluation/raw/phase16-eval-001/Q13-evidence-ev-b09b172a6034f940.json`
- `experiments/evaluation/raw/phase16-eval-001/Q13-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q13-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-evidence-ev-107b202ada89fbf8.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-evidence-ev-1e0aa2cafa33adff.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-evidence-ev-32f54b63ed3fe891.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-evidence-ev-3c9fdce6bbd51d75.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-evidence-ev-cf61b1fc93c8bd8b.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-evidence-ev-ffd4d719c7c0784e.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q14-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-evidence-ev-0a12a9cc5ac98357.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-evidence-ev-0fc6f60099839844.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-evidence-ev-2b73cd05d4307a98.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-evidence-ev-3808b2c77be83452.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-evidence-ev-8c7acbed01a4c50a.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-evidence-ev-ed9066ed1579e51f.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q15-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q16-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q16-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q17-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q17-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q18-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q18-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q19-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q19-query.json`
- `experiments/evaluation/raw/phase16-eval-001/Q20-explain.json`
- `experiments/evaluation/raw/phase16-eval-001/Q20-query.json`
- `experiments/evaluation/raw/phase16-eval-001/RUN-STATUS.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-018057ace91d6a46.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-4a4d46fd9b84f20c.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-53a6ad1c5c984141.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-55d5c2ae79e874b4.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-675bc8b4397925ab.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-6de2acf669d197a4.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-8d23cea42bcc8813.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-8de1cbd6b5eb4c5c.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-9ba5a8d72a254955.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-acfbf6baeb472954.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-da69b43e45e31a04.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-evidence-ev-f1e2ab1219fdcf7c.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q01-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-1474e57381ded08f.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-1d564f6afda05fad.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-1ee71e374cb1ed17.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-38bda265b4e3fb70.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-5e335ec669353fe1.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-729ec4460b67cb60.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-79696641f2e97348.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-9b244e139f828481.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-bdd916bb28381764.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-e47b31adda26932d.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-e48f6e4c2aa0d7ba.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-evidence-ev-ebbb3b16f637b094.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q02-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-0ecc6873bbecc6d3.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-3b50f517aea57aab.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-5c58778c0ec50e6d.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-5f6527af8280face.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-6825b7751d963f9c.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-6ab41c1a3ca1a0ff.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-79cce78661254e28.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-93c9633634c68a78.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-a6f2f7a6164e8a03.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-d26413cb5514e3fa.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-ea115dcb46cce384.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-evidence-ev-ec31ed72d4e89e69.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q03-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-0f2740cb697feffd.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-108aef50f35f37f7.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-18a6eb3d971ea732.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-2ff7968826865ca9.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-453e116c912af918.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-596c88312d1afa2b.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-64df92b1e6a28596.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-78dc57f6b3755616.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-a1a179c5488204c0.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-d88e9deab29b0c0f.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-df4a8f96898feefc.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-evidence-ev-e36288bea6a22ca6.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q04-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q05-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q05-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q06-evidence-ev-cc3b62e071d49b16.json`
- `experiments/evaluation/raw/phase16-eval-002/Q06-evidence-ev-f4e7d072d3c7122b.json`
- `experiments/evaluation/raw/phase16-eval-002/Q06-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q06-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q07-evidence-ev-9da74bb1fb93fedf.json`
- `experiments/evaluation/raw/phase16-eval-002/Q07-evidence-ev-c9dc2d01008cd0a6.json`
- `experiments/evaluation/raw/phase16-eval-002/Q07-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q07-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q08-evidence-ev-480a367b4b86043a.json`
- `experiments/evaluation/raw/phase16-eval-002/Q08-evidence-ev-a447839ec8f520b5.json`
- `experiments/evaluation/raw/phase16-eval-002/Q08-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q08-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q09-evidence-ev-5e50aee1a25de1e2.json`
- `experiments/evaluation/raw/phase16-eval-002/Q09-evidence-ev-b8fa882f2f0ac43a.json`
- `experiments/evaluation/raw/phase16-eval-002/Q09-evidence-ev-e442ba381bb05fd6.json`
- `experiments/evaluation/raw/phase16-eval-002/Q09-evidence-ev-ee8374f086c69f05.json`
- `experiments/evaluation/raw/phase16-eval-002/Q09-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q09-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q10-evidence-ev-14a15897b4c1e84f.json`
- `experiments/evaluation/raw/phase16-eval-002/Q10-evidence-ev-1ae06de0ff249f4e.json`
- `experiments/evaluation/raw/phase16-eval-002/Q10-evidence-ev-9fac4b18d3852830.json`
- `experiments/evaluation/raw/phase16-eval-002/Q10-evidence-ev-cb31fb54c8d803b1.json`
- `experiments/evaluation/raw/phase16-eval-002/Q10-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q10-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q11-evidence-ev-1f5c75d7e8b47ab4.json`
- `experiments/evaluation/raw/phase16-eval-002/Q11-evidence-ev-303dfb98c9c6eba6.json`
- `experiments/evaluation/raw/phase16-eval-002/Q11-evidence-ev-3a3c0cbd8579265f.json`
- `experiments/evaluation/raw/phase16-eval-002/Q11-evidence-ev-52667392b10771b1.json`
- `experiments/evaluation/raw/phase16-eval-002/Q11-evidence-ev-d246793f2554964e.json`
- `experiments/evaluation/raw/phase16-eval-002/Q11-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q11-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q12-evidence-ev-150cbc52e7149397.json`
- `experiments/evaluation/raw/phase16-eval-002/Q12-evidence-ev-2bcaf95f943a59cc.json`
- `experiments/evaluation/raw/phase16-eval-002/Q12-evidence-ev-59768eabb3b5b053.json`
- `experiments/evaluation/raw/phase16-eval-002/Q12-evidence-ev-a5f46c1f59a110e5.json`
- `experiments/evaluation/raw/phase16-eval-002/Q12-evidence-ev-f685d41aa8b21486.json`
- `experiments/evaluation/raw/phase16-eval-002/Q12-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q12-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-344978888810fa77.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-36b4c0f591d7f7ef.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-5cbb72b5fcb81dc0.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-7da4044102bd2580.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-aac57da6493dd263.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-b82296bd3d1077f3.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-beda462e0f813f23.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-cec9d922c4cb6200.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-d8a761e24fd63bb1.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-e9a0e867d7b4aee8.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-f768f915c90a92c6.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-fb096da321ef0d02.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-evidence-ev-ffcee9d428585afc.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q13-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-evidence-ev-5efb19f9dcb14028.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-evidence-ev-9d24a795c4c310bf.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-evidence-ev-badb3709bc21f6af.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-evidence-ev-dc9edbe2535d7b5e.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-evidence-ev-e0dda40b02e696c7.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-evidence-ev-e4c6a3a86183315b.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q14-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-evidence-ev-3fe4e551419cd562.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-evidence-ev-56ac2cc314a737b1.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-evidence-ev-693a2aab996dedd5.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-evidence-ev-77406a65e308b4e4.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-evidence-ev-8af31498cb9045cc.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-evidence-ev-ce8dd1cc0efbfa29.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q15-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q16-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q16-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q17-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q17-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q18-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q18-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q19-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q19-query.json`
- `experiments/evaluation/raw/phase16-eval-002/Q20-explain.json`
- `experiments/evaluation/raw/phase16-eval-002/Q20-query.json`
- `experiments/evaluation/raw/phase16-eval-002/RUN-STATUS.json`
- `experiments/evaluation/raw/phase16-smoke-001/Q01-evidence-ev-5a00fdbaa6fddea0.json`
- `experiments/evaluation/raw/phase16-smoke-001/Q01-evidence-ev-bf08d15000922a5e.json`
- `experiments/evaluation/raw/phase16-smoke-001/Q01-explain.json`
- `experiments/evaluation/raw/phase16-smoke-001/Q01-query.json`
- `experiments/evaluation/raw/phase16-smoke-001/Q20-explain.json`
- `experiments/evaluation/raw/phase16-smoke-001/Q20-query.json`
- `experiments/evaluation/raw/phase16-smoke-001/RUN-STATUS.json`
- `experiments/evaluation/raw/phase16-smoke-002/Q01-evidence-ev-a62cca8229bf4df4.json`
- `experiments/evaluation/raw/phase16-smoke-002/Q01-evidence-ev-b891a86ba43a7e95.json`
- `experiments/evaluation/raw/phase16-smoke-002/Q01-explain.json`
- `experiments/evaluation/raw/phase16-smoke-002/Q01-query.json`
- `experiments/evaluation/raw/phase16-smoke-002/RUN-STATUS.json`
- `experiments/evaluation/regenerate.sh`
- `experiments/evaluation/run_live.py`
- `experiments/evaluation/score.py`
- `experiments/evaluation/write_manifest.py`

FILES MODIFIED:
- `docs/incidents/2026-11-23-graph-routes-502.md`
- `infra/terraform/autoscaling.tf`
- `infra/terraform/runtime_aws.tf`
- `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/graph/NeptuneBoundedGraph.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/runtime/graph/NeptuneBoundedGraphSpec.scala`
- `modules/services/src/main/scala/dev/scholarchain/services/runtime/AwsClientFactory.scala`
- `modules/services/src/main/scala/dev/scholarchain/services/runtime/AwsRuntime.scala`
- `modules/services/src/test/scala/dev/scholarchain/services/runtime/AwsFixture.scala`
- `modules/services/src/test/scala/dev/scholarchain/services/runtime/AwsRuntimeSpec.scala`
- `modules/storage/src/main/scala/dev/scholarchain/storage/neptune/NeptuneSdkRuntime.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/neptune/NeptuneSdkRuntimeSpec.scala`

COMMANDS RUN:
- `python3 -I experiments/evaluation/build_benchmark.py --check` (labels reproduce; run by 16-A, 16-C and the orchestrator)
- `python3 -I experiments/evaluation/run_live.py --run-id phase16-eval-001` and `--run-id phase16-eval-002` (live API, under 60/min)
- `bash experiments/evaluation/freeze_raw.sh`, `python3 experiments/evaluation/score.py`, `bash experiments/evaluation/regenerate.sh`, `python3 experiments/evaluation/write_manifest.py`
- `sbt storage/testOnly *NeptuneSdkRuntimeSpec`, `services/testOnly *AwsRuntimeSpec *RuntimeBootstrapSpec`, `rag/testOnly *NeptuneBoundedGraphSpec`
- `bash scripts/build/package-image.sh` (images `54722d3`, `e3c6618`); ECR pushes and three targeted deployments (human)
- `experiments/elasticity/probe_routes.py` and a scratch `graph_check.py` (human, token in their shell)
- `bash scripts/build/check.sh` after every source change

TEST RESULTS:
- Gate PASS, last `recorded_at=2026-11-24T07:06:22Z`; new tests for the Neptune repair fail before and pass after (storage 13/13, services 31/31, rag 28/28).
- Live evaluation, 20 benchmark questions per run, all HTTP 200:

| | `phase16-eval-001` (Neptune unreachable) | `phase16-eval-002` (Neptune repaired) |
|---|---|---|
| correct decisions | 7/20 | 12/20 |
| claims supported | 10/10 | 51/51 |
| contradictions | 0 | 0 |
| identifiers valid | 27/27 | 143/143 |
| latency p50 / p95 | 4.5 s / 7.1 s | 7.1 s / 18.9 s |

VALIDATION RESULTS: (README Phase 16 gate)
- Evaluation data is not produced by the prompt under evaluation: met. Labels come from the export tables by `build_benchmark.py`; the independent review (16-B) found no read of `raw/**` or `derived/**`, and the orchestrator verified `--check`, the generator SHA-256 and all 41 input checksums.
- Benchmark questions and labels versioned: met (`benchmark_version: v1`, input checksums, manifest SHA-256).
- Measured facts separate from interpretation: met (`docs/evaluation.md` sections 3 and 9).
- Negative results kept: met (eval-001 kept unchanged; vector-only not measurable; no graded labels so no nDCG; wrong decisions; malformed model output; five report discrepancies listed in `docs/evaluation.md` section 11).

ASSUMPTIONS: one run per question bounds no variance; eval-001 and eval-002 differ in service version and query budget, so only the fixed subset isolates the repair.

RISKS: open defects stay unrepaired: metric names not mapped (`max-team-size`), resolver floating-point comparison, malformed model output (Q01 in eval-002, Q12 in eval-003), Q13 component abstention, 43 of 56 numeric claims unscored; minor 16-B findings (coauthor retrieval unscored, unused inputs checksummed). S3 Vectors "Invalid filter" is repaired (addendum below). Vector-only retrieval is not separable through the API. The Voyage account allows 3 embedding requests per minute.

MANUAL ACTION REQUIRED: the human signs `human-gate.md`.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

## Addendum (2026-11-24): repairs 02, 02b, 02c and Orders 16-D, 16-E

Semantic retrieval never reached synthesis in eval-001 and eval-002. Three defects in one chain were
repaired by the Claude Code orchestrator session under the human-approved exception ("can you do the
vector fix now?"), each with a test that fails before and passes after, and deployed by the human
(task definitions `:12`, `:13`, `:14`): 02 (`storage-engineer`) sends several vector filter conditions
as `$and`; 02b (`rag-engineer`) keeps one index's hits when another index is refused; 02c
(`rag-engineer`) puts the hash-verified profile text into the semantic evidence item. Record:
`reports/16-repair-02-vector-filter.md`. Live Q11 then returned `verified` with a semantic-context item.

Order 16-D (`experiment-engineer`, VS Code Copilot) reran the unchanged benchmark as
`phase16-eval-003` on image `373c522`; Order 16-E (`documentation-engineer`, VS Code Copilot)
updated `docs/evaluation.md`. The orchestrator verified 144/144 raw checksums, the 21 derived-table
hashes in `manifest.json`, the benchmark SHA-256 (`8d4a9292…`, unchanged), eval-001 and eval-002
unchanged in git, and no bearer token in any raw or derived file.

FILES CREATED:
- `experiments/evaluation/derive/retrieval_modes.py`
- `experiments/evaluation/derived/phase16-eval-003/METHODS.json`
- `experiments/evaluation/derived/phase16-eval-003/abstention.csv`
- `experiments/evaluation/derived/phase16-eval-003/answers.csv`
- `experiments/evaluation/derived/phase16-eval-003/entity-resolution-export.csv`
- `experiments/evaluation/derived/phase16-eval-003/entity-resolution.csv`
- `experiments/evaluation/derived/phase16-eval-003/factory-events.csv`
- `experiments/evaluation/derived/phase16-eval-003/factory-review-findings.csv`
- `experiments/evaluation/derived/phase16-eval-003/factory-summary.json`
- `experiments/evaluation/derived/phase16-eval-003/graph-correctness.csv`
- `experiments/evaluation/derived/phase16-eval-003/graph-provenance-sample.csv`
- `experiments/evaluation/derived/phase16-eval-003/graph-spark-report.csv`
- `experiments/evaluation/derived/phase16-eval-003/performance-measures.csv`
- `experiments/evaluation/derived/phase16-eval-003/performance-runs.csv`
- `experiments/evaluation/derived/phase16-eval-003/performance-stages.csv`
- `experiments/evaluation/derived/phase16-eval-003/raw-checksums.txt`
- `experiments/evaluation/derived/phase16-eval-003/reproducibility.json`
- `experiments/evaluation/derived/phase16-eval-003/retrieval-modes.csv`
- `experiments/evaluation/derived/phase16-eval-003/retrieval-modes.json`
- `experiments/evaluation/derived/phase16-eval-003/retrieval.csv`
- `experiments/evaluation/derived/phase16-eval-003/runtime-failures.csv`
- `experiments/evaluation/derived/phase16-eval-003/summary.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-03151a1d41c892ad.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-045b70d42af5c361.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-36141e5909ebd5ff.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-55ca5f39f2f73cd2.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-5c9bc9f0fc7dc93e.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-5ec8914753fa3f54.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-82de33b66414a49e.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-8323b73b8db88e1e.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-8e53b08a877b92f3.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-c2bf8c518b769452.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-e3c6f5d762852066.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-evidence-ev-e84fde876f6a7ab8.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q01-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-16cbb864b3071f2a.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-1bf6f81be603c479.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-1da8ab1012681d29.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-1f73c90094a8cdf2.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-531f8d2e4cafbb12.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-54c771c0d3ce17fc.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-7cf191bc1c9f7dd0.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-7e49dc13b4174e58.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-b68997d828656a5f.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-bbdb41d2e3f37774.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-c2a77e9326cfef6e.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-evidence-ev-ec7aa0e280a35c63.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q02-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-089ffcd22aeb2cb8.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-160d177384adcd18.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-2379cb30a051b86a.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-331289063165243f.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-38bd038818a3927a.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-3bc0896ebac474e3.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-6279b80dac65bae6.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-6d8e6b968e7f7845.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-8c7050f35dbfb3b7.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-8c919750f7f10650.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-a8b2b0618952452a.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-evidence-ev-c17ef586b5a10fbc.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q03-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-36781ae8e4d5abfa.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-3ee4bade7eee6d23.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-4427ca43d99b1f31.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-4478c49fa28e6194.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-5a1fcf63c684c80a.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-6136584c89abc554.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-8ddfc3461b9b1b5d.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-9a756b71d158ea39.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-bab9ca912c6b55ae.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-c109ae04ac9804d6.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-c912211c77aa67bf.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-evidence-ev-fdd3725795510254.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q04-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q05-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q05-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q06-evidence-ev-062c260e5278dab5.json`
- `experiments/evaluation/raw/phase16-eval-003/Q06-evidence-ev-ad6eda10db9c87e9.json`
- `experiments/evaluation/raw/phase16-eval-003/Q06-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q06-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q07-evidence-ev-31e404c549b3f80b.json`
- `experiments/evaluation/raw/phase16-eval-003/Q07-evidence-ev-7104fd04c05e2a27.json`
- `experiments/evaluation/raw/phase16-eval-003/Q07-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q07-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q08-evidence-ev-4668cdb3aff31ac2.json`
- `experiments/evaluation/raw/phase16-eval-003/Q08-evidence-ev-bd9b31e37139bb33.json`
- `experiments/evaluation/raw/phase16-eval-003/Q08-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q08-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q09-evidence-ev-063384f64906820f.json`
- `experiments/evaluation/raw/phase16-eval-003/Q09-evidence-ev-111bfcc71fb83ac8.json`
- `experiments/evaluation/raw/phase16-eval-003/Q09-evidence-ev-9bb9561bc6a49d00.json`
- `experiments/evaluation/raw/phase16-eval-003/Q09-evidence-ev-d210d4d640ab276b.json`
- `experiments/evaluation/raw/phase16-eval-003/Q09-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q09-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q10-evidence-ev-0faab681f6edd8fd.json`
- `experiments/evaluation/raw/phase16-eval-003/Q10-evidence-ev-3b2b3128edafed86.json`
- `experiments/evaluation/raw/phase16-eval-003/Q10-evidence-ev-7d48645b325681d4.json`
- `experiments/evaluation/raw/phase16-eval-003/Q10-evidence-ev-cddee928e3d7d700.json`
- `experiments/evaluation/raw/phase16-eval-003/Q10-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q10-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-evidence-ev-06f4d7d7556db707.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-evidence-ev-2a59d2a6a869d658.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-evidence-ev-51566ea4731dea5e.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-evidence-ev-594c961d6e109fa0.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-evidence-ev-9fb767c8127f211d.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-evidence-ev-efe2cfcf13786d8e.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q11-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-145f37e9ff42449b.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-24c4e779153b1f9a.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-654c9c932397b2dc.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-8a611e08ef334f50.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-a2318eadb3cc04c4.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-a571188af6a4db89.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-abab23d26335e99c.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-d447bf7e5818ad2d.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-e2e7ae0fed811831.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-evidence-ev-fb1e2e7d10440ef7.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q12-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-0b69e6dbc8e9fcbf.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-3c7016643b1a7c5b.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-404c179919cfb919.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-463ef74677821360.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-9b81fe8280d581f7.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-9c5dc508037ab358.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-b24d009d2f5fb8b4.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-b6ba39c27ee47d65.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-cec9eb35fafee5df.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-e183eba86134cb5b.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-f9056e3d04a9b542.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-f94073862381416b.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-evidence-ev-fcac88a28751e6c8.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q13-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-evidence-ev-2027d2803f121cd0.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-evidence-ev-3924b983a2fb42f3.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-evidence-ev-7800128cf43015a2.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-evidence-ev-91a935826245edc9.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-evidence-ev-a095ab1e9d83af01.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-evidence-ev-aed46fa20d97d6e7.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q14-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-evidence-ev-0a32a96979b1e163.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-evidence-ev-191f52979d39bbe5.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-evidence-ev-821262dd43187f3b.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-evidence-ev-b0e18caae20ad28d.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-evidence-ev-b4998c95ffc4a369.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-evidence-ev-c90e60c8bb937b58.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q15-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q16-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q16-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q17-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q17-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q18-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q18-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q19-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q19-query.json`
- `experiments/evaluation/raw/phase16-eval-003/Q20-explain.json`
- `experiments/evaluation/raw/phase16-eval-003/Q20-query.json`
- `experiments/evaluation/raw/phase16-eval-003/RUN-STATUS.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-evidence-ev-0fa4888509dc7a41.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-evidence-ev-56f2ad1a75151968.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-evidence-ev-80fe382ed9d1e39d.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-evidence-ev-8a0eeeb66db20cd5.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-evidence-ev-acd3f7175e63a73a.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-evidence-ev-d366390bf10bcd04.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-explain.json`
- `experiments/evaluation/raw/phase16-smoke-003/Q11-query.json`
- `experiments/evaluation/raw/phase16-smoke-003/RUN-STATUS.json`

FILES MODIFIED:
- `docs/evaluation.md`
- `experiments/evaluation/RUN-REPORT.md`
- `experiments/evaluation/manifest.json`
- `experiments/evaluation/regenerate.sh`
- `experiments/evaluation/run_live.py`
- `experiments/evaluation/write_manifest.py`
- `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/evidence/EvidenceBuilderAgent.scala`
- `modules/rag/src/main/scala/dev/scholarchain/rag/runtime/semantic/SemanticContextAgent.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/runtime/evidence/EvidenceBuilderSpec.scala`
- `modules/rag/src/test/scala/dev/scholarchain/rag/runtime/semantic/SemanticContextAgentSpec.scala`
- `modules/storage/src/main/scala/dev/scholarchain/storage/s3vectors/S3VectorsSdkRuntime.scala`
- `modules/storage/src/test/scala/dev/scholarchain/storage/s3vectors/S3VectorsSdkRuntimeSpec.scala`

COMMANDS RUN:
- three read-only `aws s3vectors query-vectors` calls (repair 02 diagnosis)
- `sbt "storage/testOnly *S3VectorsSdkRuntimeSpec"`, `sbt "rag/testOnly *SemanticContextAgentSpec *CollaborationWorkflow*"`, `sbt "rag/testOnly *EvidenceBuilderSpec"`, `sbt rag/test`
- `bash scripts/build/package-image.sh` (images `4f3a0de`, `4c6529a`, `373c522`); ECR pushes and three targeted deployments (human)
- Q11 live checks by the human (`curl` to `/v1/query`, token in their shell)
- `python3 -I experiments/evaluation/run_live.py --run-id phase16-eval-003 --per-minute 50 --query-interval 45`, `freeze_raw.sh`, `score.py`, `regenerate.sh` (Copilot)
- `bash scripts/build/check.sh` after every source change

TEST RESULTS:
- Gate PASS for each repair (`recorded_at` 2026-11-24T17:31:26Z, 19:31:24Z, 20:32:25Z) and after 16-D (22:08:14Z) and 16-E (23:21:00Z).

| | eval-001 | eval-002 | eval-003 |
|---|---|---|---|
| correct decisions | 7/20 | 12/20 | 14/20 |
| claims supported | 10/10 | 51/51 | 66/68 |
| identifiers valid | 27/27 | 143/143 | 143/143 |
| path edges / supporting works valid | | | 50/50, 110/110 |
| latency p50 / p95 | 4.5 s / 7.1 s | 7.1 s / 18.9 s | 6.3 s / 14.9 s |
| fused retrieval (Q11, Q12) | not measurable | not measurable | R@10 0.571, P@5 1.000, claim support 0.800 |

VALIDATION RESULTS: the four README Phase 16 gate lines still hold with eval-003 added (labels unchanged, run versioned and frozen, facts and interpretation separated in `docs/evaluation.md` sections 3 and 9, negative results kept).

DEVIATION: Order 16-D set 45 s between queries. A semantic question makes two embedding calls, so Q11 and Q12 together put four calls inside about 60 s and Q12's community-index request received a Voyage 429 (`raw/phase16-eval-003/Q12-query.json`). The spacing figure was the orchestrator's error; at least 60 s after each semantic question was needed. Q12's researcher-profile retrieval succeeded. `RUN-REPORT.md` 7.6 ("under the Voyage limit by construction") is contradicted; recorded in `docs/evaluation.md` section 11, not edited.

MANUAL ACTION REQUIRED: the human signs `human-gate.md`.

NEXT GATE: Phase 16 human gate (`human-gate.md`).
