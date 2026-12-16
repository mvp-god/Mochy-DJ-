# Mochi DJ 2.7.0 Hi-Fi Audio Intelligence candidate

Built on the validated 2.6.7. Keep native recommendations, adaptive genre cache, Studio Edition, feedback, and the original audio architecture.

## Playback
The existing Crossmix incoming deck is prepared up to 25 seconds before an ordinary external-first transition, rather than 9, when the network is unmetered, online and the device work budget permits. Custom Mix It and outgoing tempo ramps retain nine seconds. The first enabled provider is a conservative hint, not proof of the selected source. Earlier arming can extend the FM protection window. Normal playlist playback requests 3 seconds of Media3 preloading only under the new budget checks, when no mixing transition is configured; Media3 decides whether it can preload. This does not guarantee seamless transitions or a fixed amount of downloaded bytes. Existing source authorization, route order and URL guards remain unchanged; no external addon endpoints are built in.

## EQ and fidelity
Optional EQ per output in the existing Equalizer screen. Phone and Bluetooth profiles use the existing route identifier, retain up to sixteen locally and reuse the shared curve for unseen devices. Devices with identical identifiers can share a profile. USB/wired retain the original shared curve, including its enabled state. Four original modest presets have conservative preamp and automatic headroom when selected. These are starting curves, not acoustic measurements or JBL firmware. Existing Sinc resampler, AudioPass, native FLAC and signal inspector remain; no new AAudio/Oboe backend or custom output-rate selector. Capture the inspector's reading ID before posting asynchronous PCM diagnostics. BitPerfect and DSP cannot both operate strictly on the same stream.

## Validation
Eight new pure policy tests, minimum 731 total. Device latency, power, crossmix/FM coordination and EQ persistence still need manual testing. No claim of lossless Bluetooth or guaranteed provider response. No independently executed Codex agents in this session; inherited profile files remain available. Provider latency learning, independent stream-resolution cache and adaptive multiband processing remain separate work.

References:
- https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager
- https://developer.android.com/blog/posts/elevating-media-playback-introducing-preloading-with-media3-part-1
- https://developer.android.com/ndk/guides/audio/
- https://developer.android.com/reference/android/media/audiofx/DynamicsProcessing
- https://www.harmanaudio.com/stories/soundboost-story.html
