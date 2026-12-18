#include "SpscRingBuffer.h"

#include <cassert>
#include <cstdio>
#include <thread>
#include <vector>

static void writeThenReadRoundTrips() {
    SpscRingBuffer rb(8);
    const float in[] = {1, 2, 3};
    assert(rb.write(in, 3) == 3);
    float out[3] = {};
    assert(rb.read(out, 3) == 3);
    assert(out[0] == 1 && out[1] == 2 && out[2] == 3);
    assert(rb.available() == 0);
}

static void overflowReturnsShortCount() {
    SpscRingBuffer rb(4);
    const float in[] = {1, 2, 3, 4, 5, 6};
    assert(rb.write(in, 6) == 4);
    assert(rb.available() == 4);
}

static void wrapsAround() {
    SpscRingBuffer rb(4);
    float out[3] = {};
    const float a[] = {1, 2, 3};
    const float b[] = {4, 5, 6};
    assert(rb.write(a, 3) == 3);
    assert(rb.read(out, 3) == 3);
    assert(rb.write(b, 3) == 3);
    assert(rb.read(out, 3) == 3);
    assert(out[0] == 4 && out[1] == 5 && out[2] == 6);
}

static void readWhenEmptyReturnsZero() {
    SpscRingBuffer rb(4);
    float out[5] = {};
    assert(rb.read(out, 5) == 0);
}

static void discardDropsOldest() {
    SpscRingBuffer rb(8);
    const float in[] = {1, 2, 3, 4, 5, 6};
    rb.write(in, 6);
    assert(rb.discard(4) == 4);
    float out[2] = {};
    assert(rb.read(out, 2) == 2);
    assert(out[0] == 5 && out[1] == 6);
}

static void concurrentProducerConsumer() {
    constexpr int kTotal = 1000000;
    constexpr int kChunk = 64;
    SpscRingBuffer rb(256);
    std::thread producer([&] {
        float chunk[kChunk];
        int next = 0;
        while (next < kTotal) {
            const int n = std::min(kChunk, kTotal - next);
            for (int i = 0; i < n; ++i) chunk[i] = static_cast<float>(next + i);
            int written = 0;
            while (written < n) written += rb.write(chunk + written, n - written);
            next += n;
        }
    });
    float buf[kChunk];
    int expected = 0;
    while (expected < kTotal) {
        const int n = rb.read(buf, kChunk);
        for (int i = 0; i < n; ++i) {
            assert(buf[i] == static_cast<float>(expected));
            ++expected;
        }
    }
    producer.join();
}

int main() {
    writeThenReadRoundTrips();
    overflowReturnsShortCount();
    wrapsAround();
    readWhenEmptyReturnsZero();
    discardDropsOldest();
    concurrentProducerConsumer();
    std::puts("ring buffer: all tests passed");
    return 0;
}
