#include "mnn_forward.h"
#include <cassert>
#include <vector>

struct FakeModule {
    int calls = 0;
    std::vector<int> result;
    std::vector<int> onForward(const std::vector<int>&) {
        ++calls;
        return result;
    }
};

int main() {
    const std::vector<int> inputs{1};
    auto valid = [](int value) { return value > 0; };
    for (const auto& result : {std::vector<int>{}, std::vector<int>{0}}) {
        FakeModule module{0, result};
        bool failed = false;
        try { littlebit::checkedForward(&module, inputs, valid); }
        catch (const std::runtime_error&) { failed = true; }
        assert(failed && module.calls == 1);
    }
    FakeModule module{0, {42}};
    assert(littlebit::checkedForward(&module, inputs, valid)[0] == 42);
    assert(module.calls == 1);
    bool failed = false;
    try { littlebit::checkedForward<FakeModule>(nullptr, inputs, valid); }
    catch (const std::runtime_error&) { failed = true; }
    assert(failed);
}
