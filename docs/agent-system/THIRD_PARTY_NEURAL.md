# Optional CrossMix analysis models

Mochi DJ 2.9.5 uses the native CrossMix and native crossfades as its playback path. Optional local ONNX inference only supplies beat/downbeat and vocal-presence evidence for bounded decoded PCM windows. It never separates or replaces the playing audio, and is not karaoke.

* Beat This!: https://github.com/CPJKU/beat_this — original research and model, upstream license and attribution there.
* Open-Unmix UMXHQ: https://github.com/sigsep/open-unmix-pytorch — original model and implementation, upstream license and attribution there.
* ONNX Runtime: https://github.com/microsoft/onnxruntime — MIT licensed Android runtime.
* Published quantized ONNX assets: https://github.com/kushagrasinghx/BitChord/releases/tag/v1.10.1

No source implementation from BitChord was transplanted; the Kotlin PCM frontend and evidence routing are project implementations. Model files are not included in the APK and download is explicit. Exact bytes and SHA-256 values are pinned in NeuralMixModels.kt. The model assets remain subject to their upstream license and attribution. Confirm the model-weight redistribution terms before offering any bundled or mirrored copy.

The profile governor bounds decode windows and inference concurrency; it suppresses optional analysis during moderate thermal pressure or battery saver. An active ONNX call may complete before the next cooperative budget check; no promise is made about a fixed device temperature or battery improvement without device tests.
