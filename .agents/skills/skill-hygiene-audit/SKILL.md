---
name: skill-hygiene-audit
description: Authoring and audit rules for skills in .agents/skills/. Use when adding, editing, merging or deleting a skill, when a skill is suspected of contradicting AGENTS.md, bloating the context, or causing repeated loops, or when the routing table needs to match the folder list.
---

# Skill hygiene and audit

Skills are prompts that persist in context. A bloated or looping skill costs every future
turn, so the bar for adding one is high and the bar for deleting one is low.

## 1. Frontmatter

- Valid YAML between `---` lines, exactly two required keys: `name` and `description`.
- `name`: lowercase-hyphen, identical to the folder name.
- `description`: one sentence, ≤ 60 words, stating **what it covers and when to use it**
  ("Use when …"). All triggering context belongs here, not in the body.
- No `allowed-tools`, no scripts, no hooks, no daemon, no network or browser tooling.

## 2. Size budget

- Body ≤ 120 lines. If it needs more, it is two skills or a `references/` file.
- Whole `.agents/skills/` stays at **7 folders max** and under ~2,500 tokens of
  frontmatter, so the model never drops a description.
- No prose that restates `AGENTS.md`; link to the rule instead of rewriting it.
- No examples longer than ~10 lines; a snippet that teaches nothing new is cut.

## 3. Contradiction rules

A skill must never instruct the agent to do any of the following:

- **Do not** run `./gradlew`, install an SDK/NDK/JDK, or "build locally to check" — CI
  compiles.
- **Do not** spawn subagents, parallel workers, or background daemons.
- **Do not** run TDD-first loops, "keep iterating until green", browser checks, or
  wait-and-poll loops.
- **Do not** add Gradle dependencies, or edit `third_party/`, `scripts/apply-patches.sh`,
  or the build workflow.
- **Do not** push `v*` tags, force-push, or auto-merge.

If `AGENTS.md` and a skill disagree, `AGENTS.md` wins and the skill is the bug.

## 4. Loop traps to reject

Delete any instruction matching these shapes:

- "keep auditing/polishing until it looks right" (no terminal condition);
- "retry until CI passes" or "run again to confirm" (duplicates the 2-strike cap);
- "check every file in the repo" (unbounded, no output);
- "consider all possible approaches" (no decision);
- any audit with no fixed checklist, count, or stop point.

Every procedure must end in a decision, a file, or a report.

## 5. Adding a skill — bounded procedure

1. Is the guidance already covered by one of the seven? → edit that one instead.
2. Is it project-specific and repeated twice or more? → it may earn a skill.
3. Write frontmatter, then ≤ 120 lines of rules — no history, no changelog.
4. Add exactly one routing row to `AGENTS.md`; keep the table sorted by area.
5. Audit pass (below), then commit skill + `AGENTS.md` together.

## 6. Audit pass (one pass, then report)

Check each and report a table of pass/fail — do not start a second sweep:

- [ ] Folder count ≤ 7 and `ls .agents/skills/` matches the routing table exactly.
- [ ] Every `SKILL.md` has valid frontmatter, `name` == folder, description ≤ 60 words.
- [ ] No forbidden instruction from §3: search each file for the banned terms named
      there and confirm every hit is a prohibition.
- [ ] No loop trap from §4: search for open-ended continuation words and confirm every
      procedure ends in a decision, a file, or a report.
- [ ] No scripts, `.git`, or non-Markdown files in any skill folder.
- [ ] No skill restates or contradicts a hard rule in `AGENTS.md`.

Two failing audits on the same item → report the finding and stop editing.
