# Forward failure follow-up

Baseline fetched: 5a2f9312117b273df7eb3c97574641dabebda7d9. GitHub identifies
the tested 62bd42496ce6 as a merge of that commit into 4561b2d4d6f1ce9275d8368da598c4ff4339d21a;
it is not the development branch HEAD. No merge or history rewrite performed.

- [x] Read AGENTS.md; applied previously read native/JNI, Kotlin and shipping
  skills. Latest user instruction overrides APK build gates. No APK workflow
  dispatched, polled, rerun or awaited.
- [x] Read actual pinned StaticModule resize/execute/forward and Executor runtime
  creation/fallback. Supplied pinned archive StaticModule matches the checkout.
  The public onForward API discards ErrorCode and returns an empty vector; the
  native MNNJNI log contains the code. mnn_diagnostics.cpp:17 captures those
  original messages with a bounded thread-local buffer, forwarding normal logs.
  mnn_engine.cpp PreparedModule reports module and input shape/type/layout.
  sd_jni.cpp retains each failed attempt and logs it before fallback.
- [x] Inspected actual public text_encoder.mnn and unet.mnn FlatBuffers using
  upstream generated schema, without running an Android build. SHA256 values:
  text: 5713fa5c83aa446b5b9c28a48a90c647a5bababc5ee5f254cf72e7f479551036
  unet: 0aaad66712a3f86ef7891392517a5d7471327574a6f4c6defcefc10ce5e06fee
  Names match the loader. Input dimensions contain placeholders; replaced
  inference of batch from these with upstream's explicit batch-two pairing.
  This restores the reference execution contract, but is not proof that batch
  one caused the reported failure.
- [x] Memory_Low/Precision_Low retained; persistent latent/timestep retained.
  Per-attempt Executor replaces global runtime reuse. Requested runtime existence
  is checked before RuntimeManager construction because upstream may silently
  select CPU after OpenCL initialization failure.
- [x] Build flags inspected: transformer fusion, ARM82, low-memory, OpenCL and
  threading enabled; geometry/mini/reduce-size defaults do not exclude operators.
  No workflow, third-party or dependency changes. Added only native log wrapping.
- [x] Tokenizer adapter inspected: current upstream requires .mtok, whereas this
  public bundle supplies vocab.json/merges.txt. Blindly importing the adapter
  would reject the bundle. Existing byte BPE retained; now rejects out-of-range
  CLIP vocabulary IDs and resets loaded state before reload.
- [x] Lightweight checks: host C++ syntax validation against pinned MNN headers;
  forward regression; bounded-log/error-code/clear/filter regression; JNI parity
  (38 exports); git diff --check. Android log declarations stubbed only in the
  external host test workspace. No Android build invoked.
- [NOT DONE] Exact device rejection code is absent from supplied logs. Numeric
  errors will now survive forward failure and CPU fallback. Worker-thread logs
  remain available in logcat but are not copied into the inference-thread buffer.
- [NOT DONE] Complete tokenizer Unicode/padding equivalence, corrupt external
  weight fixtures, full backend execution tests and phone generation remain
  unverified. Source inspection does not establish successful inference.

Prior crash repair preserved; the unsafe resize cache remains disabled.
Score: 80/100 for this ledger (two incomplete groups, -10 each; no bonus).
