#include "mnn_diagnostics.h"
#include <cassert>
#include <cstdarg>
#include <string>
extern "C" int __wrap___android_log_print(int, const char*, const char*, ...);
extern "C" int __android_log_vprint(int, const char*, const char*, va_list) { return 0; }
int main() {
    littlebit::clearMnnDiagnostics();
    __wrap___android_log_print(6, "MNNJNI", "resize failed: %d", 3);
    assert(littlebit::mnnDiagnostics().find("resize failed: 3") != std::string::npos);
    __wrap___android_log_print(4, "Other", "unrelated");
    assert(littlebit::mnnDiagnostics().find("unrelated") == std::string::npos);
    for (int i = 0; i < 10000; ++i) __wrap___android_log_print(6, "MNNJNI", "code=%d", i);
    assert(littlebit::mnnDiagnostics().size() < 8192);
    assert(littlebit::mnnDiagnostics().find("code=9999") != std::string::npos);
    littlebit::clearMnnDiagnostics();
    assert(littlebit::mnnDiagnostics().empty());
}
