// Local adapter for pinned, unmodified Queen Mary DSP. Synthetic fixture benchmarks use this exact path.
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <vector>
#include "dsp/onsets/DetectionFunction.h"
#include "dsp/tempotracking/TempoTrackV2.h"

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_mochyy_mochymusic_crossmix_QoreRhythmEngine_nativeTrack(JNIEnv* env, jobject, jfloatArray pcm) {
    constexpr int rate = 22050, hop = 256, window = 512;
    if (!pcm) return nullptr;
    const int count = env->GetArrayLength(pcm);
    if (count < rate * 8 || count > rate * 30) return nullptr;
    try {
        std::vector<float> samples(count);
        env->GetFloatArrayRegion(pcm, 0, count, samples.data());
        if (env->ExceptionCheck()) return nullptr;
        double maxAmp = 0.0;
        for (float s : samples) {
            if (!std::isfinite(s)) return nullptr;
            maxAmp = std::max(maxAmp, std::abs(static_cast<double>(s)));
        }
        if (maxAmp < 0.0001) return nullptr;
        DFConfig config{};
        config.DFType = DF_COMPLEXSD;
        config.stepSize = hop;
        config.frameLength = window;
        config.dbRise = 3;
        config.adaptiveWhitening = false;
        config.whiteningRelaxCoeff = -1;
        config.whiteningFloor = -1;
        DetectionFunction detection(config);
        std::vector<double> detections;
        detections.reserve(count / hop);
        double frame[window];
        // First frame begins at actual sample zero. Only completely observed windows.
        for (int at = 0; at + window <= count; at += hop) {
            for (int i = 0; i < window; ++i) frame[i] = samples[at+i];
            const double value = detection.processTimeDomain(frame);
            if (!std::isfinite(value)) return nullptr;
            detections.push_back(value);
        }
        while (!detections.empty() && detections.back() <= 0.0) detections.pop_back();
        if (detections.size() < 512) return nullptr;
        std::vector<double> df(detections.begin()+2, detections.end());
        std::vector<int> periods(df.size()/128+1);
        TempoTrackV2 tracker(rate, hop);
        tracker.calculateBeatPeriod(df, periods);
        std::vector<double> beats;
        tracker.calculateBeats(df, periods, beats);
        std::vector<double> times;
        for (double beat : beats) {
            const double ms = (beat * hop + hop / 2.0) * 1000.0 / rate;
            if (std::isfinite(ms) && ms >= 0 && ms < count * 1000.0 / rate &&
                (times.empty() || ms > times.back())) times.push_back(ms);
        }
        if (times.size() < 8) return nullptr;
        auto result = env->NewDoubleArray(static_cast<jsize>(times.size()));
        if (result) env->SetDoubleArrayRegion(result, 0, static_cast<jsize>(times.size()), times.data());
        return result;
    } catch (...) { return nullptr; }
}
