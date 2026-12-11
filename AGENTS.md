# Agent instructions

## Model-aware development and continuation

Optimise reliable, tested functionality per unit of Codex allowance, balancing speed, quality and reasoning cost. Prefer Luna for well-specified implementation, UI, repetitive coding, straightforward fixes, tests, documentation and packaging; Sol Light for targeted work needing stronger implementation; Sol Medium for substantial features, architecture, ambiguous tasks, debugging and integration; Sol High for difficult engineering, migrations and refactoring; Astra Medium/High for independent architecture/security/data-integrity audits and hard unresolved problems. Reserve Extra High for exceptional complexity or failed lower-effort attempts. Distinguish implementation volume from reasoning complexity. Adapt to actual available models and allowance; do not assume exact cost ratios.

Continue autonomously through implementation, tests, debugging and refinement. Do not stop prematurely merely to switch models. At a natural checkpoint where a different model or effort materially improves efficiency or quality, finish and commit a coherent unit, update persistent project documentation, and recommend the most economical capable model. Respect existing branch, push, review and release rules; do not override them.

Where further work is appropriate, conclude with:
- **Development status:** completed work and actual verification.
- **Recommended next model:** model and reasoning effort, with concise rationale. If the current model remains optimal, say so.
- **Continuation prompt:** complete copy-ready standalone prompt for the next pass, including repository, branch, latest relevant commit SHA, files/docs to inspect, current status, prioritised objectives, architectural constraints, known defects/blockers, tests and acceptance criteria, and instruction to implement and test autonomously rather than just plan. Maintain enough repository context that the next developer need not reconstruct chat history.

Do not manufacture extra work or model changes when genuinely complete. Minimise repeated context processing, unnecessary reasoning, manual intervention and avoidable rework.
