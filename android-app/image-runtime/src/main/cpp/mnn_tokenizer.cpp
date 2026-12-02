#include "mnn_tokenizer.h"

#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <utility>

namespace littlebit {
namespace {

// Reads a flat JSON object of {"token": id, ...}. The CLIP vocab is flat, so a
// focused scanner is smaller and safer than a general-purpose JSON library.
bool parseVocab(const std::string& text, std::unordered_map<std::string, int>* out) {
    size_t i = 0;
    auto skip = [&]() {
        while (i < text.size() && std::isspace(static_cast<unsigned char>(text[i]))) ++i;
    };
    auto readString = [&](std::string* value) -> bool {
        if (i >= text.size() || text[i] != '"') return false;
        ++i;
        value->clear();
        while (i < text.size()) {
            char c = text[i++];
            if (c == '"') return true;
            if (c != '\\') {
                value->push_back(c);
                continue;
            }
            if (i >= text.size()) return false;
            char e = text[i++];
            switch (e) {
                case '"': value->push_back('"'); break;
                case '\\': value->push_back('\\'); break;
                case '/': value->push_back('/'); break;
                case 'b': value->push_back('\b'); break;
                case 'f': value->push_back('\f'); break;
                case 'n': value->push_back('\n'); break;
                case 'r': value->push_back('\r'); break;
                case 't': value->push_back('\t'); break;
                case 'u': {
                    if (i + 4 > text.size()) return false;
                    unsigned code = 0;
                    for (int k = 0; k < 4; ++k) {
                        char h = text[i++];
                        code <<= 4;
                        if (h >= '0' && h <= '9') code |= static_cast<unsigned>(h - '0');
                        else if (h >= 'a' && h <= 'f') code |= static_cast<unsigned>(h - 'a' + 10);
                        else if (h >= 'A' && h <= 'F') code |= static_cast<unsigned>(h - 'A' + 10);
                        else return false;
                    }
                    // CLIP vocab stores astral tokens as a UTF-16 surrogate pair.
                    if (code >= 0xD800 && code <= 0xDBFF && i + 6 <= text.size() &&
                        text[i] == '\\' && text[i + 1] == 'u') {
                        unsigned low = 0;
                        bool ok = true;
                        for (int k = 2; k < 6; ++k) {
                            char h = text[i + k];
                            low <<= 4;
                            if (h >= '0' && h <= '9') low |= static_cast<unsigned>(h - '0');
                            else if (h >= 'a' && h <= 'f') low |= static_cast<unsigned>(h - 'a' + 10);
                            else if (h >= 'A' && h <= 'F') low |= static_cast<unsigned>(h - 'A' + 10);
                            else { ok = false; break; }
                        }
                        if (ok && low >= 0xDC00 && low <= 0xDFFF) {
                            i += 6;
                            code = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00);
                        }
                    }
                    if (code < 0x80) {
                        value->push_back(static_cast<char>(code));
                    } else if (code < 0x800) {
                        value->push_back(static_cast<char>(0xC0 | (code >> 6)));
                        value->push_back(static_cast<char>(0x80 | (code & 0x3F)));
                    } else if (code < 0x10000) {
                        value->push_back(static_cast<char>(0xE0 | (code >> 12)));
                        value->push_back(static_cast<char>(0x80 | ((code >> 6) & 0x3F)));
                        value->push_back(static_cast<char>(0x80 | (code & 0x3F)));
                    } else {
                        value->push_back(static_cast<char>(0xF0 | (code >> 18)));
                        value->push_back(static_cast<char>(0x80 | ((code >> 12) & 0x3F)));
                        value->push_back(static_cast<char>(0x80 | ((code >> 6) & 0x3F)));
                        value->push_back(static_cast<char>(0x80 | (code & 0x3F)));
                    }
                    break;
                }
                default: return false;
            }
        }
        return false;
    };
    skip();
    if (i >= text.size() || text[i] != '{') return false;
    ++i;
    while (true) {
        skip();
        if (i < text.size() && text[i] == '}') return true;
        std::string key;
        if (!readString(&key)) return false;
        skip();
        if (i >= text.size() || text[i] != ':') return false;
        ++i;
        skip();
        bool negative = false;
        if (i < text.size() && text[i] == '-') { negative = true; ++i; }
        if (i >= text.size() || !std::isdigit(static_cast<unsigned char>(text[i]))) return false;
        long long value = 0;
        while (i < text.size() && std::isdigit(static_cast<unsigned char>(text[i]))) {
            value = value * 10 + (text[i++] - '0');
            if (value > 0x7FFFFFFFLL) return false;
        }
        (*out)[std::move(key)] = static_cast<int>(negative ? -value : value);
        skip();
        if (i < text.size() && text[i] == ',') { ++i; continue; }
        if (i < text.size() && text[i] == '}') return true;
        return false;
    }
}

std::string readFile(const std::string& path) {
    std::ifstream file(path, std::ios::binary);
    if (!file) return {};
    std::ostringstream buffer;
    buffer << file.rdbuf();
    return buffer.str();
}

void utf8Append(unsigned cp, std::string* out) {
    if (cp < 0x80) {
        out->push_back(static_cast<char>(cp));
    } else if (cp < 0x800) {
        out->push_back(static_cast<char>(0xC0 | (cp >> 6)));
        out->push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp < 0x10000) {
        out->push_back(static_cast<char>(0xE0 | (cp >> 12)));
        out->push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out->push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else {
        out->push_back(static_cast<char>(0xF0 | (cp >> 18)));
        out->push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
        out->push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out->push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
}

// GPT-2/CLIP byte-to-unicode table: reversible per-byte mapping so BPE can use
// printable unicode strings for arbitrary UTF-8 input bytes.
const std::unordered_map<unsigned char, std::string>& byteMap() {
    static const std::unordered_map<unsigned char, std::string> table = [] {
        std::unordered_map<unsigned char, std::string> map;
        auto set = [&](int cp) {
            std::string encoded;
            utf8Append(static_cast<unsigned>(cp), &encoded);
            map[static_cast<unsigned char>(cp)] = encoded;
        };
        for (int cp = 33; cp <= 126; ++cp) set(cp);
        for (int cp = 161; cp <= 172; ++cp) set(cp);
        for (int cp = 174; cp <= 255; ++cp) set(cp);
        int extra = 0;
        for (int b = 0; b < 256; ++b) {
            if (map.count(static_cast<unsigned char>(b))) continue;
            std::string encoded;
            utf8Append(static_cast<unsigned>(256 + extra++), &encoded);
            map[static_cast<unsigned char>(b)] = encoded;
        }
        return map;
    }();
    return table;
}

}  // namespace

bool ClipTokenizer::load(const std::string& dir, std::string* error) {
    mLoaded = false;
    mVocab.clear();
    mRanks.clear();
    const std::string vocabText = readFile(dir + "/vocab.json");
    if (vocabText.empty()) {
        if (error) *error = "Bundle is missing vocab.json (CLIP tokenizer vocabulary).";
        return false;
    }
    if (!parseVocab(vocabText, &mVocab) || mVocab.empty()) {
        if (error) *error = "vocab.json is not a valid CLIP vocabulary.";
        return false;
    }
    for (const auto& token : mVocab) {
        if (token.second < 0 || token.second >= 49408) {
            if (error) *error = "CLIP vocabulary ID exceeds the SD 1.5 embedding table.";
            return false;
        }
    }
    const std::string mergesText = readFile(dir + "/merges.txt");
    if (mergesText.empty()) {
        if (error) *error = "Bundle is missing merges.txt (CLIP BPE merges).";
        return false;
    }
    std::istringstream lines(mergesText);
    std::string line;
    int rank = 0;
    bool first = true;
    while (std::getline(lines, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (first) {
            first = false;
            // Older exports carry a `#version:` header; newer ones start with
            // the first pair. Skip only an actual header.
            if (line.rfind("#version", 0) == 0) continue;
        }
        if (line.empty()) continue;
        const auto space = line.find(' ');
        if (space == std::string::npos) continue;
        mRanks[line] = rank++;
    }
    if (mRanks.empty()) {
        if (error) *error = "merges.txt contains no CLIP BPE merge rules.";
        return false;
    }
    mLoaded = true;
    return true;
}

std::vector<int32_t> ClipTokenizer::encode(const std::string& text, int maxLen) const {
    std::vector<int32_t> ids;
    if (!mLoaded || maxLen < 2) return ids;
    ids.reserve(static_cast<size_t>(maxLen));
    ids.push_back(kBos);
    const int contentLimit = maxLen - 2;
    for (const auto& word : split(text)) {
        for (const auto& piece : bpe(word)) {
            const int id = idFor(piece);
            if (id < 0) continue;
            ids.push_back(id);
            if (static_cast<int>(ids.size()) - 1 >= contentLimit) break;
        }
        if (static_cast<int>(ids.size()) - 1 >= contentLimit) break;
    }
    ids.push_back(kEos);
    while (static_cast<int>(ids.size()) < maxLen) ids.push_back(kEos);
    return ids;
}

std::vector<std::string> ClipTokenizer::split(const std::string& text) const {
    // Mirrors CLIP's pre-tokenizer regex:
    //   's|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\s\p{L}\p{N}]+
    // Non-ASCII bytes are treated as letters (the common Latin/Cyrillic case);
    // digits are emitted one at a time, as CLIP does.
    std::vector<std::string> words;
    size_t i = 0;
    auto escaped = [](unsigned char c) { return c >= 128; };
    auto isLetter = [&](unsigned char c) { return std::isalpha(c) != 0 || escaped(c); };
    auto isDigit = [](unsigned char c) { return std::isdigit(c) != 0; };
    static const char* const kContractions[] = {"s", "t", "re", "ve", "m", "ll", "d"};
    while (i < text.size()) {
        const unsigned char c = static_cast<unsigned char>(text[i]);
        if (std::isspace(c)) {
            ++i;
            continue;
        }
        std::string token;
        if (c == '\'') {
            bool matched = false;
            for (const char* suffix : kContractions) {
                const size_t length = std::strlen(suffix);
                if (i + 1 + length > text.size()) continue;
                bool same = true;
                for (size_t k = 0; k < length; ++k) {
                    const unsigned char x = static_cast<unsigned char>(text[i + 1 + k]);
                    if (std::tolower(x) != static_cast<unsigned char>(suffix[k])) {
                        same = false;
                        break;
                    }
                }
                if (!same) continue;
                token.push_back('\'');
                for (size_t k = 0; k < length; ++k) {
                    token.push_back(static_cast<char>(
                        std::tolower(static_cast<unsigned char>(text[i + 1 + k]))));
                }
                i += 1 + length;
                words.push_back(std::move(token));
                matched = true;
                break;
            }
            if (matched) continue;
        }
        if (isLetter(c)) {
            while (i < text.size()) {
                const unsigned char x = static_cast<unsigned char>(text[i]);
                if (!isLetter(x)) break;
                token.push_back(static_cast<char>(std::tolower(x)));
                ++i;
            }
        } else if (isDigit(c)) {
            token.push_back(text[i++]);
        } else {
            while (i < text.size()) {
                const unsigned char x = static_cast<unsigned char>(text[i]);
                if (std::isspace(x) || isLetter(x) || isDigit(x)) break;
                token.push_back(static_cast<char>(x));
                ++i;
            }
        }
        if (!token.empty()) words.push_back(std::move(token));
    }
    return words;
}

std::vector<std::string> ClipTokenizer::bpe(const std::string& token) const {
    std::vector<std::string> parts;
    parts.reserve(token.size());
    for (unsigned char b : token) parts.push_back(byteMap().at(b));
    // CLIP marks the word end on its last symbol (`word</w>`), matching the
    // vocabulary entries and the reference `bpe` routine.
    if (!parts.empty()) parts.back() += "</w>";
    while (parts.size() > 1) {
        int bestRank = -1;
        size_t bestIndex = 0;
        for (size_t k = 0; k + 1 < parts.size(); ++k) {
            const auto found = mRanks.find(parts[k] + " " + parts[k + 1]);
            if (found == mRanks.end()) continue;
            if (bestRank < 0 || found->second < bestRank) {
                bestRank = found->second;
                bestIndex = k;
            }
        }
        if (bestRank < 0) break;
        // CLIP merges every non-overlapping occurrence of the lowest-ranked
        // bigram before re-scanning, exactly like `bpe_simple`.
        const std::string first = parts[bestIndex];
        const std::string second = parts[bestIndex + 1];
        std::vector<std::string> merged;
        merged.reserve(parts.size());
        for (size_t k = 0; k < parts.size();) {
            if (k + 1 < parts.size() && parts[k] == first && parts[k + 1] == second) {
                merged.push_back(first + second);
                k += 2;
            } else {
                merged.push_back(std::move(parts[k]));
                ++k;
            }
        }
        parts.swap(merged);
    }
    return parts;
}

int ClipTokenizer::idFor(const std::string& token) const {
    const auto found = mVocab.find(token);
    return found == mVocab.end() ? -1 : found->second;
}

}  // namespace littlebit
