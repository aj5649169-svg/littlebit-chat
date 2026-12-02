# MNN image repair — feat/v3.0.1-prep

Baseline: 6a450d383d76cd715bed3d8407ea86ba6c5286aa.

## Evidence and task ledger

- [x] Extracted both supplied archives under the workspace work/upstream directory.
  The two stable_diffusion.cpp files compare byte-identical. Read upstream load,
  forwardWithResizeCache, text_encoder, unet, step_plms and vae_decoder.
- [x] Retrieved native-symbols artifact 15484741746 from run 46638517269.
  Its manifest identifies 6f45fc157e1a5c5722c672b0ddce3208b7513578 despite the
  run metadata identifying another SHA. Independently read the ELF GNU note:
  bea4cb9e21c1cfcecb63654c48e784e143512eae, matching the device report.
  Preserved archive and extracted libraries in workspace work/.
- [x] Symbolicated all supplied offsets with addr2line after verifying the ID:
  CPURaster.cpp:399 → Pipeline.cpp:1048 → Pipeline.cpp:956 → Session.cpp:396
  → StaticModule.cpp:904 → Module.cpp:522 → Module.cpp:528 →
  mnn_engine.cpp:217 → mnn_engine.cpp:546/647 → sd_jni.cpp:326.
  This establishes resize-cache preparation as the reported crash path.
- [x] Removed optional resize-cache preparation; ordinary upstream onForward
  propagates failure. mnn_forward.h:10 and mnn_engine.cpp:226 validate outputs.
  Native fake-module regression covers failed resize/empty result, invalid
  result, null module and exactly one successful execution. Built and passed
  with host g++ -std=c++17 -Wall -Wextra -Werror (no Android toolchain used).
- [x] sd_jni.cpp:319 assigns the chosen backend to the request. Removed the
  render-time cancellation reset that discarded cancellation during staging.
- [x] Adopted upstream Memory_Low/Precision_Low configuration and persistent
  latent/timestep input allocations (mnn_engine.cpp:254,528). Retained batch-one
  support for compatible bundles; batch-two follows upstream CFG ordering.
  Detached predictions before the next forward and detached sampled latents
  before storing history, avoiding module-output aliasing and retained graphs.
- [x] Matched upstream PLMS final alpha to alphas[0] (mnn_engine.cpp:616).
  Corrected mask direction to match the declared 255=repaint contract.
  Validated CLIP batch/sequence dimensions and nine-channel input requirements.
- [x] Added native load, runtime, forward, step, scheduler and failure logs.
  JNI declarations unchanged; scripts/verify-jni-exports.py passes 38 exports.
  Full first-party diff reviewed; git diff --check passes.
- [x] Inspected Module.cpp:350–398: filename-based upstream load automatically
  supplies model.mnn.weight and resets the runtime external-file setting.
  Retained this loading route and sequential module destruction before runtime
  destruction. Read JNI bridge, Kotlin SdNative and image memory handoff in
  ChatViewModel:760–845; chat releases its model before acquiring IMAGE lease.
- [NOT DONE] Physical CPU/OpenCL/Auto generation and cancellation tests require
  the RMX5030 and imported bundle. No physical-device success is claimed.
- [NOT DONE] Complete tokenizer equivalence: upstream now requires tokenizer.mtok
  and MNN_BUILD_LLM; existing vocab.json/merges.txt import remains supported.
  Read the existing tokenizer and upstream adapter, but Unicode normalization,
  padding/export compatibility and full tokenizer differential fixtures remain.
- [NOT DONE] Exhaustive backend/kernel and Android upstream integration audit,
  external-weight corruption fixtures and end-to-end scheduler/model fixtures.
  Inspected the specific StaticModule, Pipeline and CPURaster failure sites;
  other kernel implementations were not read in full. Do not treat this scoped
  crash repair as proof of the entire requested engine audit.
- [NOT DONE] APK/static CI results pending push; existing symbol-upload workflow
  remains unchanged. No local Gradle/JDK/NDK/CMake invocation.

No main changes, merges, tags, dependency additions or protected-path edits.
The complete requested repair remains unaccepted until outstanding items pass.
Score: 60/100 before CI (four outstanding ledger groups, -10 each); no completion
or physical-device bonus claimed. Audit was not time-boxed.
