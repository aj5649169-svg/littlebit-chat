---
name: python-tooling
description: Python 3 rules for LittleBit Chat repo scripts and automation. Use when writing or editing scripts/*.py, patch or release helpers, JSON/CSV inspection, file layout checks, or any one-off automation that must run with no third-party packages.
---

# Python tooling

Scripts in this repo are read by humans, run in CI or a bare sandbox, and must never
pull dependencies or touch the network.

## 1. Baseline

- Python 3.10+ syntax, standard library only. If a task seems to need `requests`,
  `numpy`, `pyyaml`, or `rich`, it does not belong in `scripts/`.
- `#!/usr/bin/env python3`, module docstring stating what it does and how to run it,
  `if __name__ == "__main__": main()`.
- Type-hint public functions; keep helpers private with a leading underscore.
- No global mutable state; pass what a function needs as a parameter.

## 2. Files and paths

- `pathlib.Path` everywhere. No `os.path.join`, no string concatenation of paths.
- Resolve repo-relative paths from an explicit root (`Path(__file__).resolve().parents[1]`)
  or a CLI argument — never from the process CWD alone.
- Always pass `encoding="utf-8"` to `open()`; JSON via `json.load`/`json.dump` with
  `indent=2`, `sort_keys=False`, and a trailing newline.
- Read/write text with `with open(...)`; use `read_text`/`write_text` for small files.
- Never write outside the repo; never `shutil.rmtree` a path that was not built from a
  literal or an explicit user argument.

## 3. CLI behavior

- `argparse` with a real `description`, typed args, and `--dry-run` for anything that
  mutates or deletes.
- Exit `0` on success, non-zero on failure. Errors go to `stderr` via
  `print(..., file=sys.stderr)` — never silently `pass`.
- Print one line per action, machine-readable where CI parses it (`key: value` or JSON).
- Idempotent by default: re-running must not duplicate edits, appends or downloads.

## 4. Safety

- No secrets, tokens or keystore material in logs, filenames or committed output.
- Never `subprocess` with `shell=True` and interpolated strings; pass a list.
- Check `subprocess.run(..., check=True)` and let a non-zero exit fail the script.
- Never auto-commit, auto-push, or tag. Scripts report; the operator decides.
- No `time.sleep` polling loops; if waiting is unavoidable, bound it with a deadline and
  fail loudly on timeout.

## 5. Shape

- Functions under ~40 lines, one job each. Nesting at most three levels — return early.
- Prefer comprehensions for simple maps/filters, loops when there are side effects.
- `dataclass` for structured records instead of dicts with string keys.
- Docstrings on non-obvious logic; no comments restating the code.
