#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>

#include "SpscRingBuffer.h"

struct PlaybackTargets {
    int32_t target;
    int32_t max;
};

// The cushion must cover one input chunk plus one output chunk; sizing it from the output burst
// alone starves the output whenever input callbacks are larger (legacy mics, VOICE_COMMUNICATION).
inline PlaybackTargets playbackTargets(int32_t inBurst, int32_t outBurst) {
    const int32_t target = inBurst + outBurst;
    return {target, target + 2 * std::max(inBurst, outBurst)};
}

// Consumer side of the playback ring, called from the output callback only. Plays silence until
// `target` frames are queued, re-primes after an underrun, and trims to `target` past `max`
// (input clock faster than output). Real-time safe: no locks, no allocation.
class PlaybackPump {
 public:
    // Call only while no output callback is running (before the stream starts).
    void configure(PlaybackTargets t) {
        target_ = t.target;
        max_ = t.max;
        primed_ = false;
        wasPrimed_ = false;
        underrun_.store(0, std::memory_order_relaxed);
        trimmed_.store(0, std::memory_order_relaxed);
    }

    void pull(SpscRingBuffer& ring, float* out, int32_t frames, bool countUnderrun) {
        const int32_t available = ring.available();
        if (!primed_) {
            if (available < target_) {
                std::memset(out, 0, sizeof(float) * frames);
                // Start-up silence is not a gap; silence while re-priming after an underrun is.
                if (wasPrimed_ && countUnderrun) underrun_.fetch_add(frames, std::memory_order_relaxed);
                return;
            }
            primed_ = true;
            wasPrimed_ = true;
        }
        if (available > max_) trimmed_.fetch_add(ring.discard(available - target_), std::memory_order_relaxed);
        const int32_t got = ring.read(out, frames);
        if (got < frames) {
            std::memset(out + got, 0, sizeof(float) * (frames - got));
            if (countUnderrun) underrun_.fetch_add(frames - got, std::memory_order_relaxed);
            primed_ = false;
        }
    }

    int64_t underrunFrames() const { return underrun_.load(std::memory_order_relaxed); }
    int64_t trimmedFrames() const { return trimmed_.load(std::memory_order_relaxed); }

 private:
    int32_t target_ = 0;
    int32_t max_ = 0;
    bool primed_ = false;
    bool wasPrimed_ = false;
    std::atomic<int64_t> underrun_{0};
    std::atomic<int64_t> trimmed_{0};
};
