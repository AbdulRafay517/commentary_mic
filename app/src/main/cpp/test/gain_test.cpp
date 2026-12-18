#include "Gain.h"

#include <cassert>
#include <cmath>
#include <cstdio>

int main() {
    assert(std::fabs(dbToGain(0.f) - 1.f) < 1e-6f);
    assert(std::fabs(dbToGain(6.f) - 1.9953f) < 1e-3f);
    assert(std::fabs(dbToGain(-40.f) - dbToGain(-12.f)) < 1e-6f);  // clamped
    assert(std::fabs(dbToGain(99.f) - dbToGain(24.f)) < 1e-6f);
    float in[3] = {0.25f, 0.9f, -0.9f};
    float out[3];
    applyGain(in, out, 3, 2.f);
    assert(out[0] == 0.5f && out[1] == 1.f && out[2] == -1.f);  // clipped
    std::puts("gain: all tests passed");
    return 0;
}
