# Research record

## Reference folder: NOT ACCESSED

The contract points at
`https://drive.google.com/drive/folders/1OaCtaqhZt9HHRMjTpPAS2tp2J6Rwllig` (competitor sources +
the Qodana SARIF). This workspace has no Google Drive credential and no browser session for that
account, so **no archive from that folder was read**. The Qodana findings used here come from the
SARIF appendix embedded in the master prompt, not from the Drive copy.

Nothing in this branch was copied from a competitor. No code, asset, string or algorithm was
transplanted, so no new third-party notice is required.

To unblock: attach the archives (or grant Drive access through the connected account) and record for
each one: filename, source URL, revision/hash, licence, and the paths actually inspected. Extraction
must use a traversal/symlink/size-safe routine; no build script from an archive may be executed.

## Technique review that did happen (first-party + pinned upstream)

| Topic | Source of truth used | Decision |
|---|---|---|
| Thread/batch/GPU-layer policy | llama.cpp `common` argument semantics (already vendor-pinned); Android thermal/ADB guidance | Implemented as an explicit, testable policy in Rust + Kotlin; never derived from a device marketing name. |
| GGUF header | `gguf.h` constants (`GGUF_MAGIC`, v2/v3 layout) as used by the pinned loader; Kotlin `GgufHeader` | Re-implemented as a *validator only*, with caps and bounds checks. The loader stays authoritative. |
| KV accounting | Existing calibrated `RamBudgetEstimator` constants (weights ×1.15, Vulkan 320 MiB, per-token KV) | Ported to Rust so the arithmetic is unit-tested; the Kotlin estimator is unchanged. |
| UTF-8 across token boundaries | `std::str::from_utf8` error semantics (`valid_up_to`, `error_len`) | Incremental decoder that holds at most 3 bytes and emits U+FFFD rather than dropping text. |
| Think/channel tags | Existing `ThinkBlocks` behaviour and the models' channel tokens | A streaming splitter that holds a partial tag suffix; `ThinkBlocks.split` remains the authority for stored text. |
| Arbiter | Existing `EngineCoordinator` owner/lease/use-counter design | Same invariants expressed as a generation-scoped state machine with tests. |
| Benchmark statistics | Standard nearest-rank percentile definition | Integer-only median/p95/score; no fabricated thresholds. |

## Deliberately rejected

* Switching engines (LiteRT/Candle/MLC) — would discard the patched Q1_0/KleidiAI path and the
  MNN image pipeline.
* A React Native or JS layer.
* Copying competitor UI or inference code without a licence record.
* Adding an async runtime to Rust for six synchronous functions.

## Evidence rules applied to this branch

* No benchmark number appears anywhere unless a tool produced it. None did.
* No `CI-VERIFIED` or `DEVICE-VERIFIED` label is used yet.
* No upstream file is cited by line number unless it was actually opened; the submodules are not
  checked out in this workspace, so no upstream `file:line` citation is made.
