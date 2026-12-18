#include "AudioEngine.h"

#include <android/log.h>

#include <algorithm>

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

oboe::DataCallbackResult AudioEngine::onInput(const float* data, int32_t frames) {
    if (outputOpen_.load(std::memory_order_relaxed)) {
        const int32_t queued = playbackRing_->write(data, frames);
        trimmedFrames_.fetch_add(frames - queued, std::memory_order_relaxed);
    }
    const int32_t recorded = recordRing_->write(data, frames);
    recordOverflowFrames_.fetch_add(frames - recorded, std::memory_order_relaxed);
    inputFrames_.fetch_add(frames, std::memory_order_relaxed);
    return oboe::DataCallbackResult::Continue;
}

oboe::DataCallbackResult AudioEngine::onOutput(float* data, int32_t frames) {
    playbackPump_.pull(*playbackRing_, data, frames, inputFrames_.load(std::memory_order_relaxed) > 0);
    outputFrames_.fetch_add(frames, std::memory_order_relaxed);
    return oboe::DataCallbackResult::Continue;
}

oboe::Result AudioEngine::start(int32_t inputDeviceId, int32_t outputDeviceId, int32_t inputPreset) {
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
    oboe::Result result = in.openStream(input_);
    if (result != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "open input failed: %s", oboe::convertToText(result));
        closeAllLocked();
        return result;
    }

    oboe::AudioStreamBuilder out;
    out.setDirection(oboe::Direction::Output)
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

    const int32_t inBurst = input_->getFramesPerBurst();
    const int32_t outBurst = output_->getFramesPerBurst();
    const PlaybackTargets targets = playbackTargets(inBurst, outBurst);
    output_->setBufferSizeInFrames(2 * outBurst);
    playbackPump_.configure(targets);
    playbackRing_ = std::make_unique<SpscRingBuffer>(targets.max + 8 * std::max(inBurst, outBurst));
    recordRing_ = std::make_unique<SpscRingBuffer>(kRecordRingFrames);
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
    inputLost_ = false;
    outputLost_ = false;
    lastInputXRuns_ = 0;
    lastOutputXRuns_ = 0;
    actualInputId_ = 0;
    actualOutputId_ = 0;
    sampleRate_ = 0;
}
