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

## Competitor survey (public sources, read from upstream project pages and repositories)

These entries were checked against the public project pages and repository READMEs. The archives in
the Drive folder were **not** read, so the table records the public claims only. No source code
was copied. Android-specific behaviour was not verified on a device.

| Project | Licence | Runtime / format | Android status (as published) | Source |
|---|---|---|---|---|
| ChatterUI | AGPL-3.0 | llama.cpp, GGUF | Native Android chat front-end | https://github.com/Vali-98/ChatterUI |
| PocketPal AI | MIT | llama.cpp, GGUF | Android and iOS app | https://github.com/a-ghorbani/pocketpal-ai |
| Google AI Edge Gallery / LiteRT-LM | Apache-2.0 | `.litertlm`, CPU/GPU/NPU delegates | Android app and SDK | https://github.com/google-ai-edge/gallery ; https://developers.google.com/edge/litert-lm/android |
| Alibaba MNN | Apache-2.0 | `.mnn` | C++ inference engine with Android builds | https://github.com/alibaba/MNN |
| MLC LLM | Apache-2.0 | Compiled per-model backends (TVM) | Android deployment guide | https://llm.mlc.ai/docs/deploy/android.html ; https://github.com/mlc-ai/mlc-llm |
| SmolChat-Android | Apache-2.0 | llama.cpp, GGUF | Native Android app | https://github.com/shubham0204/SmolChat-Android |
| llama.cpp | MIT | GGUF | Upstream engine used by this app (pinned `6aee508`) | https://github.com/ggml-org/llama.cpp |
| Candle | Apache-2.0 | Safetensors / GGML | Rust ML framework; **Android status unverified** | https://github.com/huggingface/candle |

What this changes for the app: the engine stays llama.cpp (as ChatterUI, PocketPal and SmolChat do),
because the Q1_0 kernel and KleidiAI path are already patched into it. Adopted ideas, at the level of
behaviour rather than code: per-model preset selection (PocketPal, ChatterUI) and an explicit
memory warning before a large load. LiteRT-LM and MLC are not adopted because they would replace the
engine and the MNN image path.

## Technique review that did happen (first-party + pinned upstream)

| Topic | Source of truth used | Decision |
|---|---|---|
| Thread/batch/GPU-layer policy | llama.cpp `common` argument semantics (already vendor-pinned); Android thermal/ADB guidance | Implemented as an explicit, testable policy in Rust + Kotlin; never derived from a device marketing name. |
| GGUF header | `gguf.h` constants (`GGUF_MAGIC`, v2/v3 layout) as used by the pinned loader; Kotlin `GgufHeader` | Re-implemented as a *validator only*, with caps and bounds checks. The loader stays authoritative. |
| KV accounting | Existing calibrated `RamBudgetEstimator` constants (weights ×1.15, Vulkan 320 MiB, per-token KV) | Ported to Rust so the arithmetic is unit-tested; the Kotlin estimator is unchanged. |
| UTF-8 across token boundaries | `std::str::from_utf8` error semantics (`valid_up_to`, `error_len`) | Incremental decoder that holds at most 3 bytes and emits U+FFFD rather than dropping text. |
| Think/channel tags | Existing `ThinkBlocks` behaviour and the models' channel tokens | A streaming splitter (`stream.rs` + `ThinkBlocks.StreamSplitter` fallback) tracking code fences, inline code, Gemma 4 `<\|channel>`, `[THINK]`, `<thought>`, `<\|begin_of_thought\|>` and leaked control tokens. |
| Local embeddings & context retrieval | Pinned `llama.cpp` `6aee508` (`include/llama.h`, `src/llama-context.cpp`) | Causal chat GGUFs loaded in-app have `LLAMA_POOLING_TYPE_NONE`; computing embeddings on an active causal KV context would mutate/invalidate chat state and requires a dedicated pooled encoder GGUF not present in the repository. Implemented bounded BM25 `LexicalContextRetriever` (`RetrievalMode.LEXICAL`) plus a pluggable `LocalEmbeddingProvider` contract instead of mislabeling lexical search as semantic. |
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
