# AGENTS.md

## Graphify (required on every codebase)
- If `graphify-out/graph.json` is missing, run `graphify update .` and make sure `graphify-out/` is gitignored.
- Run `graphify query "<question>"` before grepping or reading source files.
- Run `graphify update .` after changing code.

## Working with the user
- Before touching the codebase, read the whole prompt and come back with any questions first. Start coding only after they're answered.
- When something looks wrong, don't just state the problem: propose several solutions, each with its tradeoffs.
