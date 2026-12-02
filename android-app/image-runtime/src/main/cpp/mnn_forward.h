#pragma once

#include <stdexcept>

namespace littlebit {

// One ordinary forward only: a failed resize must never be followed by a
// resize-cache fix or a second execution. Kept independent of MNN for tests.
template <class Module, class Inputs, class Validate>
auto checkedForward(Module* module, const Inputs& inputs, Validate validate) {
    if (!module) throw std::runtime_error("MNN module is missing.");
    auto outputs = module->onForward(inputs);
    if (outputs.empty()) throw std::runtime_error("MNN module forward failed.");
    for (const auto& output : outputs) {
        if (!validate(output)) {
            throw std::runtime_error("MNN module returned an unreadable output.");
        }
    }
    return outputs;
}

} // namespace littlebit
