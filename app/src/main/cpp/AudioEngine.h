#pragma once

#include <oboe/Oboe.h>

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <vector>

#include "PlaybackPolicy.h"
#include "SpscRingBuffer.h"

// Two independent Oboe callback streams. The input callback is the only producer and fans
// captured PCM into a playback ring and a recording ring; losing the output never stops capture.
class AudioEngine {
 public:
    static constexpr int kStatsSize = 18;
    static constexpr int32_t kSampleRate = 48000;
    static constexpr int32_t kRecordRingFrames = 2 * kSampleRate;

    AudioEngine();
    ~AudioEngine();

    oboe::Result start(int32_t inputDeviceId, int32_t outputDeviceId, int32_t inputPreset, bool allocateSession);
    void setGainDb(float db);
    int32_t inputSessionId();
    void stop();
    void closeOutput();
    int32_t readRecording(float* dst, int32_t maxFrames);
    void stats(int64_t* out);

 private:
    class InputCallback;
    class OutputCallback;

    oboe::DataCallbackResult onInput(const float* data, int32_t frames);
    oboe::DataCallbackResult onOutput(float* data, int32_t frames);
    void fanOut(const float* data, int32_t frames);  // input callback only
    void closeAllLocked();
    void resetCountersLocked();

    std::mutex lifecycleMutex_;  // never taken in data callbacks
    std::shared_ptr<InputCallback> inputCallback_;
    std::shared_ptr<OutputCallback> outputCallback_;
    std::shared_ptr<oboe::AudioStream> input_;
    std::shared_ptr<oboe::AudioStream> output_;
    std::unique_ptr<SpscRingBuffer> playbackRing_;
    std::unique_ptr<SpscRingBuffer> recordRing_;
    std::vector<float> gainScratch_;  // sized in start(), written only by the input callback

    PlaybackPump playbackPump_;
    int32_t actualInputId_ = 0;
    int32_t actualOutputId_ = 0;
    int32_t sampleRate_ = 0;
    int32_t inputBurst_ = 0;
    int32_t outputBurst_ = 0;
    int64_t lastInputXRuns_ = 0;
    int64_t lastOutputXRuns_ = 0;

    std::atomic<int64_t> inputFrames_{0};
    std::atomic<int64_t> outputFrames_{0};
    std::atomic<int64_t> trimmedFrames_{0};
    std::atomic<int64_t> recordOverflowFrames_{0};
    std::atomic<int64_t> recordRingPeakFrames_{0};  // session max fill of the record ring
    std::atomic<int32_t> inputPeakMilli_{0};        // peak |sample| since the last stats read
    std::atomic<float> gain_{1.f};
    std::atomic<bool> inputLost_{false};
    std::atomic<bool> outputLost_{false};
    std::atomic<bool> outputOpen_{false};
    std::atomic<oboe::AudioStream*> inputStream_{nullptr};   // current streams, for error callbacks
    std::atomic<oboe::AudioStream*> outputStream_{nullptr};
};
