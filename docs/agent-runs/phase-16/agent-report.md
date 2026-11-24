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

RISKS: open defects stay unrepaired: metric names not mapped (`max-team-size`), S3 Vectors "Invalid filter", resolver floating-point comparison, malformed model output on Q01; minor 16-B findings (coauthor retrieval unscored, unused inputs checksummed). Latency p95 near 19 s.

MANUAL ACTION REQUIRED: the human signs `human-gate.md`.

BLOCKED-ON OWNER: none

BLOCKED-ON EVIDENCE: none

NEXT GATE: Phase 16 human gate (`human-gate.md`).
