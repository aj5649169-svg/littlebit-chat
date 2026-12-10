# JNI resolves these names/descriptors at runtime via FindClass/GetMethodID.
-keep class com.littlebit.chat.engine.LlamaJni { *; }
-keep interface com.littlebit.chat.engine.LlamaEngine$ProgressCallback { *; }
-keep interface com.littlebit.chat.engine.LlamaEngine$TokenCallback { *; }
-keepclassmembers class * implements com.littlebit.chat.engine.LlamaEngine$ProgressCallback { public *; }
-keepclassmembers class * implements com.littlebit.chat.engine.LlamaEngine$TokenCallback { public *; }
# History uses explicit org.json keys; its schema is independent of JVM names.
-keepnames class com.littlebit.chat.data.ModelEntry
-keepnames class com.littlebit.chat.data.ChatMessage
-keepnames class com.littlebit.chat.data.ChatSession

-keep class com.littlebit.chat.studio.SdNative { *; }
-keep class com.littlebit.chat.engine.RustCore { *; }
-keepclasseswithmembers,includedescriptorclasses class com.littlebit.chat.engine.RustCore { native <methods>; }

# JNI entry points are resolved by the exact `Java_<package>_<Class>_<method>`
# symbol, so R8 must not rename or remove the declaring class or any native
# method, even when no Kotlin call site references it directly.
-keepclasseswithmembers,includedescriptorclasses class com.littlebit.chat.engine.LlamaJni { native <methods>; }
-keepclasseswithmembers,includedescriptorclasses class com.littlebit.chat.studio.SdNative { native <methods>; }
-keep class com.littlebit.chat.engine.LlamaEngine$TokenCallback { *; }
-keep class com.littlebit.chat.engine.LlamaEngine$ProgressCallback { *; }

# STAB-04: last_crash.txt must keep real file names and line numbers, so a
# release report points at the failing frame instead of "Unknown Source".
-keepattributes SourceFile,LineNumberTable,Exceptions

# tasks-audio 1.2.0 has no consumer rules. The native audio library resolves
# these entry points and Java result factories/constructors by their binary names.
-keepclasseswithmembers,includedescriptorclasses class com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriber { native <methods>; }
-keepclasseswithmembers,includedescriptorclasses class com.google.mediapipe.tasks.audio.texttospeech.MediaPipeTtsJni { native <methods>; }
-keep class com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriberResult { *; }
-keep class com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriberResult$Segment { *; }
-keep class com.google.mediapipe.tasks.audio.texttospeech.AudioChunk { public <init>(...); }
-keep class com.google.mediapipe.tasks.audio.texttospeech.AudioResult { public <init>(...); }
-keep class com.google.mediapipe.tasks.audio.texttospeech.VoiceInfo { public <init>(...); }
-keep class com.google.mediapipe.tasks.audio.texttospeech.WordTimestamp { public <init>(...); }

# Both speech tasks build MediaPipe option messages before entering JNI.
# Protobuf Lite generated messages expose their fields to the generated
# serializers, so their members must survive shrinking. The rule is scoped to
# the two packages the app actually instantiates (task options and the proto
# messages they embed) and keeps members only, instead of every class under
# com.google.mediapipe.** plus its class name.
-keepclassmembers class com.google.mediapipe.tasks.audio.** extends com.google.protobuf.GeneratedMessageLite { *; }
-keepclassmembers class com.google.mediapipe.proto.** extends com.google.protobuf.GeneratedMessageLite { *; }

# Pocket Station ships as libs/pocketstation-sdk-0.2.0.aar, a local file
# dependency. Its embedded consumer rules are applied by AGP, but the only build
# that runs R8 is the release build, which this branch does not produce until the
# owner asks for a signed artifact. Stating the same keeps here makes a minified
# build that strips the JNI bridge or the manifest-declared service impossible
# regardless of how the AAR is resolved; R8 tolerates the duplication.
-keep class org.pocketstation.sdk.NativeBridge { *; }
-keep class org.pocketstation.sdk.PocketStationService { *; }
-keep class org.pocketstation.sdk.PocketStationException { *; }
