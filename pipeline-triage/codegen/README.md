# Code generation kit

- **Use this:** [CLAUDE_CODE.md](CLAUDE_CODE.md) — Claude Code (headless), per-step model, independent verification, token/cost log.
- Plan: `prompts/00-20` (front matter: `id`, `model`, `title`, `context`, `verify`); fixed APIs: `contract.md`; coding rules: `system-prompt.md`.
- `triage_codegen.py` is the shared engine (step parsing, verify, state). It can also drive any local OpenAI-compatible/Ollama model
  (`python codegen/triage_codegen.py --help`), which needs a ~19 GB model download, so it is not used on this machine.
- Self-tests: `python -m unittest discover -s codegen/tests`
