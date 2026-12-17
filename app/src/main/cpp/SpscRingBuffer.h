#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>

// Single-producer/single-consumer mono float ring. Allocates only in the constructor,
// so write/read/discard are safe to call from real-time audio callbacks.
class SpscRingBuffer {
 public:
    explicit SpscRingBuffer(int32_t capacityFrames)
        : capacity_(capacityFrames), data_(std::make_unique<float[]>(capacityFrames)) {}

    int32_t write(const float* src, int32_t frames) {
        const int64_t w = writeIndex_.load(std::memory_order_relaxed);
        const int64_t r = readIndex_.load(std::memory_order_acquire);
        const int32_t n = std::min<int32_t>(frames, capacity_ - static_cast<int32_t>(w - r));
        if (n <= 0) return 0;
        copyIn(w, src, n);
        writeIndex_.store(w + n, std::memory_order_release);
        return n;
    }

    int32_t read(float* dst, int32_t frames) {
        const int64_t r = readIndex_.load(std::memory_order_relaxed);
        const int64_t w = writeIndex_.load(std::memory_order_acquire);
        const int32_t n = std::min<int32_t>(frames, static_cast<int32_t>(w - r));
        if (n <= 0) return 0;
        copyOut(r, dst, n);
        readIndex_.store(r + n, std::memory_order_release);
        return n;
    }

    // Consumer side only: drops the oldest frames.
    int32_t discard(int32_t frames) {
        const int64_t r = readIndex_.load(std::memory_order_relaxed);
        const int64_t w = writeIndex_.load(std::memory_order_acquire);
        const int32_t n = std::min<int32_t>(frames, static_cast<int32_t>(w - r));
        if (n <= 0) return 0;
        readIndex_.store(r + n, std::memory_order_release);
        return n;
    }

    int32_t available() const {
        return static_cast<int32_t>(writeIndex_.load(std::memory_order_acquire) -
                                    readIndex_.load(std::memory_order_acquire));
    }

    int32_t capacity() const { return capacity_; }

 private:
    void copyIn(int64_t index, const float* src, int32_t n) {
        const auto start = static_cast<int32_t>(index % capacity_);
        const int32_t first = std::min(n, capacity_ - start);
        std::memcpy(data_.get() + start, src, sizeof(float) * first);
        std::memcpy(data_.get(), src + first, sizeof(float) * (n - first));
    }

    void copyOut(int64_t index, float* dst, int32_t n) const {
        const auto start = static_cast<int32_t>(index % capacity_);
        const int32_t first = std::min(n, capacity_ - start);
        std::memcpy(dst, data_.get() + start, sizeof(float) * first);
        std::memcpy(dst + first, data_.get(), sizeof(float) * (n - first));
    }

    const int32_t capacity_;
    std::unique_ptr<float[]> data_;
    std::atomic<int64_t> writeIndex_{0};
    std::atomic<int64_t> readIndex_{0};
};
