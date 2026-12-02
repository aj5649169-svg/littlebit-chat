#include "mnn_diagnostics.h"
#include <android/log.h>
#include <cstdarg>
#include <cstdio>
#include <cstring>

namespace {
thread_local char messages[8192] = {};
thread_local size_t used = 0;
}
namespace littlebit {
void clearMnnDiagnostics() { used = 0; messages[0] = 0; }
std::string mnnDiagnostics() { return std::string(messages, used); }
}
// Capture the original static MNN library diagnostics on the inference thread.
// No allocations or exceptions may escape this C logging boundary.
extern "C" int __wrap___android_log_print(int priority, const char* tag, const char* format, ...) {
    va_list args;
    va_start(args, format);
    va_list copy;
    va_copy(copy, args);
    if (tag && std::strcmp(tag, "MNNJNI") == 0) {
        char line[2048];
        int count = std::vsnprintf(line, sizeof(line), format, copy);
        if (count > 0) {
            size_t length = static_cast<size_t>(count);
            if (length >= sizeof(line)) length = sizeof(line) - 1;
            if (used + length + 2 >= sizeof(messages)) used = 0;
            std::memcpy(messages + used, line, length);
            used += length;
            messages[used++] = '\n';
            messages[used] = 0;
        }
    }
    va_end(copy);
    int result = __android_log_vprint(priority, tag, format, args);
    va_end(args);
    return result;
}
