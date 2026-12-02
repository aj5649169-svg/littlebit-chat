//
// mnn_tokenizer.h
//
// Clean-room CLIP BPE tokenizer for the in-process MNN Stable Diffusion 1.5
// bundle. Reads the official CLIP `vocab.json` + `merges.txt` pair, which is
// Apache-2.0 compatible metadata published with the model weights.
//
#ifndef LITTLEBIT_MNN_TOKENIZER_H
#define LITTLEBIT_MNN_TOKENIZER_H

#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

namespace littlebit {

class ClipTokenizer {
public:
    // `dir` must contain vocab.json and merges.txt.
    bool load(const std::string& dir, std::string* error);

    // Returns exactly `maxLen` ids: BOS, content (truncated to maxLen-2), EOS,
    // then EOS padding. Empty text still yields BOS + EOS + padding.
    std::vector<int32_t> encode(const std::string& text, int maxLen) const;

    static constexpr int kBos = 49406;
    static constexpr int kEos = 49407;

private:
    std::vector<std::string> split(const std::string& text) const;
    std::vector<std::string> bpe(const std::string& token) const;
    int idFor(const std::string& token) const;

    std::unordered_map<std::string, int> mVocab;
    std::unordered_map<std::string, int> mRanks;
    bool mLoaded = false;
};

}  // namespace littlebit

#endif  // LITTLEBIT_MNN_TOKENIZER_H
