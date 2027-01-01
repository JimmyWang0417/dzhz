#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

namespace dzhz {
inline bool fitsBuffer(int32_t length, size_t capacity) {
    return length >= 0 && static_cast<size_t>(length) <= capacity;
}

// DzhzRead dequeues only when it can copy the whole command. A cancellation can
// change the head between the size probe and the copy, including to an empty queue.
template<class Read>
bool readCommand(Read read, std::string& result) {
    int32_t required = read(nullptr, 0);
    for (int attempt = 0; attempt < 3 && required > 0; ++attempt) {
        result.resize(static_cast<size_t>(required));
        const int32_t actual = read(result.data(), required);
        if (fitsBuffer(actual, result.size())) {
            result.resize(static_cast<size_t>(actual));
            return true;
        }
        required = actual;
    }
    result.clear();
    // Never spin on the UI thread. The caller can retry on the next event loop turn.
    return required == 0;
}
} // namespace dzhz
