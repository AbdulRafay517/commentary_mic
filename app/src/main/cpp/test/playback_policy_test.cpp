#include "PlaybackPolicy.h"

#include <cassert>
#include <cstdio>
#include <vector>

namespace {
constexpr int kRate = 48000;

struct Result {
    int64_t underrun;
    int64_t trimmed;
    int32_t maxAvailable;
};

// Drives producer/consumer on a shared frame clock; the consumer runs first on ties (worst case).
// extraEvery > 0 makes the producer write one extra frame every `extraEvery` callbacks (clock drift).
Result simulate(int32_t inBurst, int32_t outBurst, int seconds, int extraEvery = 0, int gapStart = -1, int gapLen = 0) {
    const PlaybackTargets t = playbackTargets(inBurst, outBurst);
    SpscRingBuffer ring(8 * std::max(inBurst, outBurst) + t.max);
    PlaybackPump pump;
    pump.configure(t);
    std::vector<float> in(inBurst + 1, 0.5f), out(outBurst);
    int64_t inCalls = 0;
    int32_t maxAvailable = 0;
    for (int64_t f = 0; f < static_cast<int64_t>(kRate) * seconds; f += 16) {
        if (f % outBurst == 0) pump.pull(ring, out.data(), outBurst, true);
        const bool inGap = gapStart >= 0 && f >= gapStart && f < gapStart + gapLen;
        if (f % inBurst == 0 && !inGap) {
            ++inCalls;
            const int32_t n = (extraEvery > 0 && inCalls % extraEvery == 0) ? inBurst + 1 : inBurst;
            ring.write(in.data(), n);
        }
        maxAvailable = std::max(maxAvailable, ring.available());
    }
    return {pump.underrunFrames(), pump.trimmedFrames(), maxAvailable};
}

void mismatchedBurstsDoNotStarve() {
    const Result r = simulate(480, 96, 10);
    std::printf("480/96: underrun=%lld trimmed=%lld\n", (long long)r.underrun, (long long)r.trimmed);
    assert(r.underrun + r.trimmed < 1000);  // was ~28.8k/s each with 2x/4x outBurst
}

void equalBurstsAreSmooth() {
    const Result r = simulate(96, 96, 10);
    assert(r.underrun == 0);
    assert(r.trimmed == 0);
}

void startupSilenceIsNotAnUnderrun() {
    const PlaybackTargets t = playbackTargets(96, 96);
    SpscRingBuffer ring(1024);
    PlaybackPump pump;
    pump.configure(t);
    float out[96];
    pump.pull(ring, out, 96, true);  // nothing captured yet: priming silence
    assert(pump.underrunFrames() == 0);
}

void reprimesAfterInputGap() {
    // 50 ms producer gap in the middle: the gap is counted, then playback re-primes and runs clean.
    const Result r = simulate(96, 96, 4, 0, kRate, kRate / 20);
    assert(r.underrun > 0);
    assert(r.underrun < kRate / 10);
}

void driftKeepsLatencyBounded() {
    const PlaybackTargets t = playbackTargets(192, 96);
    const Result r = simulate(192, 96, 60, 50);  // producer ~100 ppm fast
    assert(r.trimmed > 0);
    assert(r.maxAvailable <= t.max + 192 + 1);
}
}  // namespace

int main() {
    mismatchedBurstsDoNotStarve();
    equalBurstsAreSmooth();
    startupSilenceIsNotAnUnderrun();
    reprimesAfterInputGap();
    driftKeepsLatencyBounded();
    std::puts("playback policy: all tests passed");
    return 0;
}
