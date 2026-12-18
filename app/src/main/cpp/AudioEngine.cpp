#include "AudioEngine.h"

#include <android/log.h>

#include <algorithm>
#include <cmath>

#include "Gain.h"

namespace {
constexpr const char* kTag = "CommentaryMicEngine";

int64_t latencyMicros(const std::shared_ptr<oboe::AudioStream>& stream) {
    auto latency = stream->calculateLatencyMillis();
    return latency ? static_cast<int64_t>(latency.value() * 1000.0) : -1;
}
}  // namespace

class AudioEngine::InputCallback : public oboe::AudioStreamDataCallback,
                                   public oboe::AudioStreamErrorCallback {
 public:
    explicit InputCallback(AudioEngine& engine) : engine_(engine) {}
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* audioData, int32_t numFrames) override {
        return engine_.onInput(static_cast<const float*>(audioData), numFrames);
    }
    // Before close, so the poll sees the loss a close() earlier; the pointer check drops a late
    // error from a previous session's stream (the callback object is shared across sessions).
    void onErrorBeforeClose(oboe::AudioStream* stream, oboe::Result) override {
        if (stream == engine_.inputStream_.load()) engine_.inputLost_.store(true, std::memory_order_relaxed);
    }

 private:
    AudioEngine& engine_;
};

class AudioEngine::OutputCallback : public oboe::AudioStreamDataCallback,
                                    public oboe::AudioStreamErrorCallback {
 public:
    explicit OutputCallback(AudioEngine& engine) : engine_(engine) {}
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* audioData, int32_t numFrames) override {
        return engine_.onOutput(static_cast<float*>(audioData), numFrames);
    }
    // No reopen here: FR-11 forbids falling back to another output.
    void onErrorBeforeClose(oboe::AudioStream* stream, oboe::Result) override {
        if (stream != engine_.outputStream_.load()) return;
        engine_.outputOpen_.store(false, std::memory_order_relaxed);
        engine_.outputLost_.store(true, std::memory_order_relaxed);
    }

 private:
    AudioEngine& engine_;
};

AudioEngine::AudioEngine()
    : inputCallback_(std::make_shared<InputCallback>(*this)),
      outputCallback_(std::make_shared<OutputCallback>(*this)) {}

AudioEngine::~AudioEngine() { stop(); }

oboe::DataCallbackResult AudioEngine::onInput(const float* in, int32_t frames) {
    const float gain = gain_.load(std::memory_order_relaxed);
    const auto capacity = static_cast<int32_t>(gainScratch_.size());
    if (gain == 1.f || capacity <= 0) {
        fanOut(in, frames);
    } else {
        // A callback can exceed the scratch buffer: gain it in pieces rather than skip it.
        for (int32_t offset = 0; offset < frames; offset += capacity) {
            const int32_t n = std::min(capacity, frames - offset);
            applyGain(in + offset, gainScratch_.data(), n, gain);
            fanOut(gainScratch_.data(), n);
        }
    }
    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::fanOut(const float* data, int32_t frames) {
    float peak = 0.f;
    for (int32_t i = 0; i < frames; ++i) peak = std::max(peak, std::fabs(data[i]));
    const auto peakMilli = static_cast<int32_t>(peak * 1000.f);
    int32_t prev = inputPeakMilli_.load(std::memory_order_relaxed);
    while (peakMilli > prev && !inputPeakMilli_.compare_exchange_weak(prev, peakMilli, std::memory_order_relaxed)) {
    }
    if (outputOpen_.load(std::memory_order_relaxed)) {
        const int32_t queued = playbackRing_->write(data, frames);
        trimmedFrames_.fetch_add(frames - queued, std::memory_order_relaxed);
    }
    const int32_t recorded = recordRing_->write(data, frames);
    recordOverflowFrames_.fetch_add(frames - recorded, std::memory_order_relaxed);
    const int64_t fill = recordRing_->available();
    if (fill > recordRingPeakFrames_.load(std::memory_order_relaxed)) {
        recordRingPeakFrames_.store(fill, std::memory_order_relaxed);  // single writer: this callback
    }
    inputFrames_.fetch_add(frames, std::memory_order_relaxed);
}

oboe::DataCallbackResult AudioEngine::onOutput(float* data, int32_t frames) {
    playbackPump_.pull(*playbackRing_, data, frames, inputFrames_.load(std::memory_order_relaxed) > 0);
    outputFrames_.fetch_add(frames, std::memory_order_relaxed);
    return oboe::DataCallbackResult::Continue;
}

oboe::Result AudioEngine::start(int32_t inputDeviceId, int32_t outputDeviceId, int32_t inputPreset,
                                bool allocateSession) {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    closeAllLocked();
    resetCountersLocked();

    oboe::AudioStreamBuilder in;
    in.setDirection(oboe::Direction::Input)
        ->setDeviceId(inputDeviceId)
        ->setInputPreset(static_cast<oboe::InputPreset>(inputPreset))
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setSampleRate(kSampleRate)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setDataCallback(inputCallback_)
        ->setErrorCallback(inputCallback_);
    // An allocated session lets android.media.audiofx attach, but may cost the low-latency path.
    if (allocateSession) in.setSessionId(oboe::SessionId::Allocate);
    oboe::Result result = in.openStream(input_);
    if (result != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "open input failed: %s", oboe::convertToText(result));
        closeAllLocked();
        return result;
    }

    oboe::AudioStreamBuilder out;
    out.setDirection(oboe::Direction::Output)
        ->setUsage(oboe::Usage::Media)          // PRD §15: monitoring is media playback of speech
        ->setContentType(oboe::ContentType::Speech)
        ->setDeviceId(outputDeviceId)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setSampleRate(kSampleRate)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setDataCallback(outputCallback_)
        ->setErrorCallback(outputCallback_);
    result = out.openStream(output_);
    if (result != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "open output failed: %s", oboe::convertToText(result));
        closeAllLocked();
        return result;
    }

    const int32_t inBurst = inputBurst_ = input_->getFramesPerBurst();
    const int32_t outBurst = outputBurst_ = output_->getFramesPerBurst();
    const PlaybackTargets targets = playbackTargets(inBurst, outBurst);
    output_->setBufferSizeInFrames(2 * outBurst);
    playbackPump_.configure(targets);
    playbackRing_ = std::make_unique<SpscRingBuffer>(targets.max + 8 * std::max(inBurst, outBurst));
    recordRing_ = std::make_unique<SpscRingBuffer>(kRecordRingFrames);
    gainScratch_.assign(input_->getBufferCapacityInFrames(), 0.f);
    actualInputId_ = input_->getDeviceId();
    actualOutputId_ = output_->getDeviceId();
    sampleRate_ = input_->getSampleRate();
    inputStream_.store(input_.get());
    outputStream_.store(output_.get());
    outputOpen_.store(true, std::memory_order_relaxed);

    result = output_->requestStart();
    if (result == oboe::Result::OK) result = input_->requestStart();
    if (result != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "start failed: %s", oboe::convertToText(result));
        closeAllLocked();
    }
    return result;
}

void AudioEngine::setGainDb(float db) { gain_.store(dbToGain(db), std::memory_order_relaxed); }

int32_t AudioEngine::inputSessionId() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    if (!input_) return 0;
    const int32_t id = input_->getSessionId();
    return id > 0 ? id : 0;
}

void AudioEngine::stop() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    closeAllLocked();
}

void AudioEngine::closeOutput() {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    outputOpen_.store(false, std::memory_order_relaxed);
    outputStream_.store(nullptr);
    if (output_) {
        output_->stop();
        output_->close();
        output_.reset();
    }
}

// The record ring outlives stop() so the recording worker can drain it before the next start.
int32_t AudioEngine::readRecording(float* dst, int32_t maxFrames) {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    return recordRing_ ? recordRing_->read(dst, maxFrames) : 0;
}

void AudioEngine::stats(int64_t* out) {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    const bool inputLost = inputLost_.load(std::memory_order_relaxed);
    const bool outputOpen = outputOpen_.load(std::memory_order_relaxed);
    int64_t inLatency = -1;
    int64_t outLatency = -1;
    if (input_ && !inputLost) {
        inLatency = latencyMicros(input_);
        if (auto x = input_->getXRunCount()) lastInputXRuns_ = x.value();
        actualInputId_ = input_->getDeviceId();
    }
    if (output_ && outputOpen) {
        outLatency = latencyMicros(output_);
        // ponytail: routes without timestamps (earpiece) report no latency; the device buffer is a
        // lower bound that leaves out the HAL/DSP path. Swap in OboeTester numbers per route if needed.
        if (outLatency < 0 && sampleRate_ > 0) {
            outLatency = static_cast<int64_t>(output_->getBufferSizeInFrames()) * 1000000 / sampleRate_;
        }
        if (auto x = output_->getXRunCount()) lastOutputXRuns_ = x.value();
        actualOutputId_ = output_->getDeviceId();
    }
    out[0] = inputFrames_.load(std::memory_order_relaxed);
    out[1] = outputFrames_.load(std::memory_order_relaxed);
    out[2] = playbackPump_.underrunFrames();
    out[3] = trimmedFrames_.load(std::memory_order_relaxed) + playbackPump_.trimmedFrames();
    out[4] = recordOverflowFrames_.load(std::memory_order_relaxed);
    out[5] = lastInputXRuns_;
    out[6] = lastOutputXRuns_;
    out[7] = actualInputId_;
    out[8] = actualOutputId_;
    out[9] = sampleRate_;
    out[10] = inLatency;
    out[11] = outLatency;
    out[12] = playbackRing_ ? playbackRing_->available() : 0;
    out[13] = (inputLost ? 1 : 0) | (outputLost_.load(std::memory_order_relaxed) ? 2 : 0) | (outputOpen ? 4 : 0);
    out[14] = recordRingPeakFrames_.load(std::memory_order_relaxed);
    out[15] = inputPeakMilli_.exchange(0, std::memory_order_relaxed);
    out[16] = inputBurst_;
    out[17] = outputBurst_;
}

// Output first: stopping input can take ~200 ms, and an output still running against a ring
// that is no longer being filled would count that shutdown as monitoring gaps.
void AudioEngine::closeAllLocked() {
    outputOpen_.store(false, std::memory_order_relaxed);
    outputStream_.store(nullptr);
    inputStream_.store(nullptr);
    if (output_) {
        output_->stop();
        output_->close();
        output_.reset();
    }
    if (input_) {
        input_->stop();
        input_->close();
        input_.reset();
    }
}

void AudioEngine::resetCountersLocked() {
    inputFrames_ = 0;
    outputFrames_ = 0;
    trimmedFrames_ = 0;
    recordOverflowFrames_ = 0;
    recordRingPeakFrames_ = 0;
    inputPeakMilli_ = 0;
    inputLost_ = false;
    outputLost_ = false;
    lastInputXRuns_ = 0;
    lastOutputXRuns_ = 0;
    actualInputId_ = 0;
    actualOutputId_ = 0;
    sampleRate_ = 0;
    inputBurst_ = 0;
    outputBurst_ = 0;
}
