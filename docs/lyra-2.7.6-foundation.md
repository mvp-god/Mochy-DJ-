# Mochi DJ 2.7.6 — Lyra Foundation
Base 2.7.5: 6eade23422cadd7f88e5bbcb6c15ed44589a9f13.
- Home uses the existing gachaPool and native recommendation shelves; no new recommendation provider.
- Explicit system speech recognition returns editable text; native VoicePicker resolves requests.
- Lightweight stereo PCM16 center cut, default off, thermal suspension at severe, no bit-perfect modification; leaving lyrics restores original audio.
- No ONNX model, no claim of isolated stems, no continuous microphone, no new FM TTS path. Spoken Lyra responses and advanced separation remain future integration work.
- CI preserves existing signed ARM64 workflow and increases minimum regression tests by 12.
