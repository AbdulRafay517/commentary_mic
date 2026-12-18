#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>

constexpr float kMinGainDb = -12.f;
constexpr float kMaxGainDb = 24.f;

inline float dbToGain(float db) { return std::pow(10.f, std::clamp(db, kMinGainDb, kMaxGainDb) / 20.f); }

// Real-time safe: no allocation, no locks. Hard clip keeps boosted speech inside full scale.
inline void applyGain(const float* in, float* out, int32_t n, float gain) {
    for (int32_t i = 0; i < n; ++i) out[i] = std::clamp(in[i] * gain, -1.f, 1.f);
}
