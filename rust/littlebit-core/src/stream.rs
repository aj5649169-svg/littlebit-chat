//! Incremental stream decoding (workstream T42).
//!
//! Two problems the Kotlin parser had to solve on every token:
//!  * a UTF-8 sequence (an emoji, Devanagari, CJK) can be split across chunks;
//!  * a control tag such as ` thinking` can be split across chunks too, and a
//!    naive per-chunk search leaks a literal `<thi` into the answer.
//!
//! [`Utf8Decoder`] reassembles code points and never emits an invalid string.
//! [`TagSplitter`] routes text into reasoning vs answer and holds back a
//! trailing fragment that could still become a tag.

/// Reassembles UTF-8 across chunk boundaries.
#[derive(Debug, Default)]
pub struct Utf8Decoder {
    pending: Vec<u8>,
}

impl Utf8Decoder {
    pub fn new() -> Self {
        Self::default()
    }

    /// Bytes held back because they are an incomplete code point.
    pub fn pending_len(&self) -> usize {
        self.pending.len()
    }

    /// Decode `input`, appending every complete character to `out`.
    ///
    /// Invalid sequences become U+FFFD instead of being dropped, so a corrupted
    /// stream degrades visibly rather than silently losing text.
    pub fn push(&mut self, input: &[u8], out: &mut String) {
        if self.pending.is_empty() {
            // Fast path: most chunks are already valid.
            if let Ok(text) = std::str::from_utf8(input) {
                out.push_str(text);
                return;
            }
        }
        self.pending.extend_from_slice(input);
        loop {
            match std::str::from_utf8(&self.pending) {
                Ok(text) => {
                    out.push_str(text);
                    self.pending.clear();
                    return;
                }
                Err(error) => {
                    let valid = error.valid_up_to();
                    if valid > 0 {
                        // Safe: `valid_up_to` is a verified UTF-8 boundary.
                        if let Ok(text) = std::str::from_utf8(&self.pending[..valid]) {
                            out.push_str(text);
                        }
                    }
                    match error.error_len() {
                        None => {
                            // Incomplete trailing code point: keep it.
                            self.pending.drain(..valid);
                            return;
                        }
                        Some(bad) => {
                            out.push('\u{FFFD}');
                            let skip = valid.saturating_add(bad);
                            if skip >= self.pending.len() {
                                self.pending.clear();
                            } else {
                                self.pending.drain(..skip);
                            }
                        }
                    }
                }
            }
        }
    }

    /// Flush an incomplete trailing code point as U+FFFD at end of stream.
    pub fn finish(&mut self, out: &mut String) -> bool {
        if self.pending.is_empty() {
            return false;
        }
        self.pending.clear();
        out.push('\u{FFFD}');
        true
    }
}

// Tags are built from escape sequences on purpose: a literal `\u{3c}` in source
// survives text tooling that eats angle brackets. More-specific tags (e.g.
// `<|channel>thought\n`) win over shorter prefixes (`<|channel>`) at the same byte offset.
const SHORT_OPEN: &str = "\u{3c}think\u{3e}";
const SHORT_CLOSE: &str = "\u{3c}/think\u{3e}";
const LONG_OPEN: &str = "\u{3c}thinking\u{3e}";
const LONG_CLOSE: &str = "\u{3c}/thinking\u{3e}";
const THOUGHT_OPEN: &str = "\u{3c}thought\u{3e}";
const THOUGHT_CLOSE: &str = "\u{3c}/thought\u{3e}";
const BRACKET_OPEN: &str = "[THINK]";
const BRACKET_CLOSE: &str = "[/THINK]";
const BOT_OPEN: &str = "\u{3c}|begin_of_thought|\u{3e}";
const BOT_CLOSE: &str = "\u{3c}|end_of_thought|\u{3e}";
const CHANNEL_THOUGHT_CRLF: &str = "\u{3c}|channel\u{3e}thought\r\n";
const CHANNEL_THOUGHT_LF: &str = "\u{3c}|channel\u{3e}thought\n";
const CHANNEL_THOUGHT: &str = "\u{3c}|channel\u{3e}thought";
const CHANNEL_ANALYSIS_CRLF: &str = "\u{3c}|channel\u{3e}analysis\r\n";
const CHANNEL_ANALYSIS_LF: &str = "\u{3c}|channel\u{3e}analysis\n";
const CHANNEL_ANALYSIS: &str = "\u{3c}|channel\u{3e}analysis";
const CHANNEL_OPEN: &str = "\u{3c}|channel\u{3e}";
const CHANNEL_CLOSE: &str = "\u{3c}channel|\u{3e}";

/// Opening delimiters across Qwen, Llama, Gemma 4 and generic reasoning models.
const OPEN_TAGS: [&str; 12] = [
    CHANNEL_THOUGHT_CRLF,
    CHANNEL_THOUGHT_LF,
    CHANNEL_THOUGHT,
    CHANNEL_ANALYSIS_CRLF,
    CHANNEL_ANALYSIS_LF,
    CHANNEL_ANALYSIS,
    BOT_OPEN,
    LONG_OPEN,
    CHANNEL_OPEN,
    THOUGHT_OPEN,
    SHORT_OPEN,
    BRACKET_OPEN,
];

/// Closing delimiters across supported models. Mismatched close tags still exit
/// reasoning safely so answer text is never swallowed.
const CLOSE_TAGS: [&str; 6] = [
    BOT_CLOSE,
    LONG_CLOSE,
    CHANNEL_CLOSE,
    THOUGHT_CLOSE,
    SHORT_CLOSE,
    BRACKET_CLOSE,
];

/// Internal control tokens that must never leak into visible answers or reasoning.
const LEAKED_CONTROL_TOKENS: [&str; 5] = [
    "\u{3c}end_of_turn\u{3e}",
    "\u{3c}start_of_turn\u{3e}",
    "\u{3c}|im_end|\u{3e}",
    "\u{3c}|im_start|\u{3e}",
    "\u{3c}|eot_id|\u{3e}",
];

/// Text produced by one [`TagSplitter::feed`] call.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Delta {
    pub reasoning: String,
    pub answer: String,
    pub opened: bool,
    pub closed: bool,
}

impl Delta {
    pub fn is_empty(&self) -> bool {
        self.reasoning.is_empty() && self.answer.is_empty() && !self.opened && !self.closed
    }
}

#[derive(Debug)]
struct CodeState {
    fence_marker: u8,
    fence_len: usize,
    inline_ticks: usize,
    at_line_start: bool,
    prev_was_nl: bool,
}

impl Default for CodeState {
    fn default() -> Self {
        Self {
            fence_marker: 0,
            fence_len: 0,
            inline_ticks: 0,
            at_line_start: true,
            prev_was_nl: false,
        }
    }
}

impl CodeState {
    fn in_code(&self) -> bool {
        self.fence_len > 0 || self.inline_ticks > 0
    }

    fn reset(&mut self) {
        *self = Self::default();
    }
}

/// Splits a streamed response into reasoning and answer segments.
#[derive(Debug, Default)]
pub struct TagSplitter {
    buffer: String,
    in_reasoning: bool,
    code: CodeState,
}

impl TagSplitter {
    pub fn new() -> Self {
        Self::default()
    }

    /// Start pre-opened inside a reasoning block (when the chat prompt already
    /// appended an opening think tag in its generation suffix).
    pub fn with_initial_reasoning(in_reasoning: bool) -> Self {
        Self {
            buffer: String::new(),
            in_reasoning,
            code: CodeState::default(),
        }
    }

    pub fn in_reasoning(&self) -> bool {
        self.in_reasoning
    }

    /// Bytes held back because they may still become a tag.
    pub fn held_len(&self) -> usize {
        self.buffer.len()
    }

    /// Feed the next chunk. `streaming` must be false for the final call so a
    /// trailing `<` is emitted instead of being held forever.
    pub fn feed(&mut self, text: &str, streaming: bool) -> Delta {
        self.buffer.push_str(text);
        let mut out = Delta::default();
        loop {
            if self.in_reasoning {
                match find_earliest_reasoning_delimiter(&self.buffer) {
                    Some((index, tag_len, true)) => {
                        out.reasoning.push_str(&self.buffer[..index]);
                        self.buffer.drain(..index + tag_len);
                        self.in_reasoning = false;
                        self.code.reset();
                        out.closed = true;
                    }
                    Some((index, ctrl_len, false)) => {
                        out.reasoning.push_str(&self.buffer[..index]);
                        self.buffer.drain(..index + ctrl_len);
                    }
                    None => {
                        let keep = if streaming {
                            partial_reasoning_suffix(&self.buffer)
                        } else {
                            self.buffer.len()
                        };
                        out.reasoning.push_str(&self.buffer[..keep]);
                        self.buffer.drain(..keep);
                        return out;
                    }
                }
                continue;
            }

            let step = scan_answer_segment(&self.buffer, &mut self.code, streaming);
            match step {
                AnswerScan::OpenTag {
                    emit_end,
                    tag_end,
                    next_code,
                } => {
                    out.answer.push_str(&self.buffer[..emit_end]);
                    self.buffer.drain(..tag_end);
                    self.in_reasoning = true;
                    self.code = next_code;
                    out.opened = true;
                }
                AnswerScan::ControlToken {
                    emit_end,
                    token_end,
                    next_code,
                } => {
                    out.answer.push_str(&self.buffer[..emit_end]);
                    self.buffer.drain(..token_end);
                    self.code = next_code;
                }
                AnswerScan::Emit {
                    safe_len,
                    next_code,
                } => {
                    out.answer.push_str(&self.buffer[..safe_len]);
                    self.buffer.drain(..safe_len);
                    self.code = next_code;
                    return out;
                }
            }
        }
    }
}

enum AnswerScan {
    OpenTag {
        emit_end: usize,
        tag_end: usize,
        next_code: CodeState,
    },
    ControlToken {
        emit_end: usize,
        token_end: usize,
        next_code: CodeState,
    },
    Emit {
        safe_len: usize,
        next_code: CodeState,
    },
}

fn scan_answer_segment(buffer: &str, initial: &CodeState, streaming: bool) -> AnswerScan {
    let bytes = buffer.as_bytes();
    let len = bytes.len();
    let mut state = CodeState {
        fence_marker: initial.fence_marker,
        fence_len: initial.fence_len,
        inline_ticks: initial.inline_ticks,
        at_line_start: initial.at_line_start,
        prev_was_nl: initial.prev_was_nl,
    };
    let mut i = 0;

    while i < len {
        // Hold back candidate line-start fence prefixes (up to 3 spaces + backticks/tildes)
        // when streaming so a 1-byte chunked ``` fence never leaks or misses.
        if streaming && state.at_line_start {
            let tail = &buffer[i..];
            if is_incomplete_fence_line(tail, state.fence_marker, state.fence_len) {
                return AnswerScan::Emit {
                    safe_len: i,
                    next_code: state,
                };
            }
        }

        if state.at_line_start {
            let parsed = parse_fence_line(bytes, i, state.fence_marker, state.fence_len);
            if let Some((consumed, new_marker, new_len)) = parsed {
                state.fence_marker = new_marker;
                state.fence_len = new_len;
                state.at_line_start = true;
                state.prev_was_nl = consumed > i && bytes[consumed - 1] == b'\n';
                i = consumed;
                continue;
            }
        }

        if !state.in_code() {
            if let Some(tag_len) = match_longest_at(&buffer[i..], &OPEN_TAGS) {
                return AnswerScan::OpenTag {
                    emit_end: i,
                    tag_end: i + tag_len,
                    next_code: CodeState::default(),
                };
            }
            if let Some(ctrl_len) = match_control_at(&buffer[i..]) {
                return AnswerScan::ControlToken {
                    emit_end: i,
                    token_end: i + ctrl_len,
                    next_code: state,
                };
            }
            if streaming && is_partial_answer_prefix(&buffer[i..]) {
                return AnswerScan::Emit {
                    safe_len: i,
                    next_code: state,
                };
            }
        }

        let b = bytes[i];
        if state.fence_len == 0 && b == b'`' {
            let mut ticks = 0usize;
            while i + ticks < len && bytes[i + ticks] == b'`' {
                ticks += 1;
            }
            // Hold trailing backticks when opening/closing inline spans so ``foo`` works reliably.
            if streaming && i + ticks == len {
                return AnswerScan::Emit {
                    safe_len: i,
                    next_code: state,
                };
            }
            if state.inline_ticks == 0 {
                state.inline_ticks = ticks;
            } else if state.inline_ticks == ticks {
                state.inline_ticks = 0;
            }
            state.at_line_start = false;
            state.prev_was_nl = false;
            i += ticks;
            continue;
        }

        if b == b'\n' {
            if state.prev_was_nl {
                state.inline_ticks = 0;
            }
            state.at_line_start = true;
            state.prev_was_nl = true;
            i += 1;
            continue;
        }

        if b != b'\r' {
            state.prev_was_nl = false;
            if state.at_line_start && b != b' ' {
                state.at_line_start = false;
            }
        }
        i += utf8_char_len(b);
    }

    AnswerScan::Emit {
        safe_len: len,
        next_code: state,
    }
}

fn utf8_char_len(first_byte: u8) -> usize {
    if first_byte < 0x80 {
        1
    } else if first_byte < 0xE0 {
        2
    } else if first_byte < 0xF0 {
        3
    } else {
        4
    }
}

fn is_incomplete_fence_line(tail: &str, cur_marker: u8, cur_len: usize) -> bool {
    let bytes = tail.as_bytes();
    let mut p = 0;
    while p < bytes.len() && p < 3 && bytes[p] == b' ' {
        p += 1;
    }
    if p == bytes.len() {
        // Still just indentation at line start.
        return !bytes.is_empty();
    }
    let ch = bytes[p];
    if ch != b'`' && ch != b'~' {
        return false;
    }
    let mut run = 0;
    while p + run < bytes.len() && bytes[p + run] == ch {
        run += 1;
    }
    if cur_len == 0 {
        // Opening fence could still be accumulating backticks or info line until `\n`.
        if run < 3 {
            return p + run == bytes.len();
        }
        return !bytes[p + run..].contains(&b'\n');
    }
    if ch == cur_marker {
        // Potential closing fence line: wait for newline or non-whitespace char.
        let mut q = p + run;
        while q < bytes.len() {
            if bytes[q] == b'\n' {
                return false;
            }
            if bytes[q] != b' ' && bytes[q] != b'\t' && bytes[q] != b'\r' {
                return false;
            }
            q += 1;
        }
        return true;
    }
    false
}

fn parse_fence_line(
    bytes: &[u8],
    start: usize,
    cur_marker: u8,
    cur_len: usize,
) -> Option<(usize, u8, usize)> {
    let mut p = start;
    let mut spaces = 0;
    while p < bytes.len() && spaces < 3 && bytes[p] == b' ' {
        spaces += 1;
        p += 1;
    }
    if p >= bytes.len() {
        return None;
    }
    let ch = bytes[p];
    if ch != b'`' && ch != b'~' {
        return None;
    }
    let mut run = 0;
    while p + run < bytes.len() && bytes[p + run] == ch {
        run += 1;
    }
    if run < 3 {
        return None;
    }
    let after = p + run;
    // Find end of this line so fence consumes through `\n` if present.
    let mut line_end = after;
    while line_end < bytes.len() && bytes[line_end] != b'\n' {
        line_end += 1;
    }
    let consumed = if line_end < bytes.len() {
        line_end + 1
    } else {
        bytes.len()
    };

    if cur_len == 0 {
        if ch == b'`' && bytes[after..line_end].contains(&b'`') {
            return None;
        }
        return Some((consumed, ch, run));
    }
    if ch == cur_marker
        && run >= cur_len
        && bytes[after..line_end]
            .iter()
            .all(|&c| c == b' ' || c == b'\t' || c == b'\r')
    {
        return Some((consumed, 0, 0));
    }
    None
}

fn match_longest_at(slice: &str, tags: &[&str]) -> Option<usize> {
    let mut best = 0usize;
    for tag in tags {
        if slice.starts_with(tag) && tag.len() > best {
            best = tag.len();
        }
    }
    (best > 0).then_some(best)
}

fn match_unused_token(slice: &str) -> Option<usize> {
    let rest = slice.strip_prefix("\u{3c}unused")?;
    let bytes = rest.as_bytes();
    let mut digits = 0usize;
    while digits < bytes.len() && digits < 4 && bytes[digits].is_ascii_digit() {
        digits += 1;
    }
    if digits > 0 && digits < bytes.len() && bytes[digits] == b'\x3e' {
        Some(7 + digits + 1)
    } else {
        None
    }
}

fn is_partial_unused_prefix(slice: &str) -> bool {
    let prefix = "\u{3c}unused";
    if slice.len() <= prefix.len() {
        return !slice.is_empty() && prefix.starts_with(slice);
    }
    let Some(rest) = slice.strip_prefix(prefix) else {
        return false;
    };
    let bytes = rest.as_bytes();
    bytes.len() <= 4 && bytes.iter().all(|b| b.is_ascii_digit())
}

fn match_control_at(slice: &str) -> Option<usize> {
    match_longest_at(slice, &LEAKED_CONTROL_TOKENS).or_else(|| match_unused_token(slice))
}

fn is_partial_answer_prefix(slice: &str) -> bool {
    if slice.is_empty() {
        return false;
    }
    OPEN_TAGS
        .iter()
        .chain(LEAKED_CONTROL_TOKENS.iter())
        .any(|tag| tag.len() > slice.len() && tag.starts_with(slice))
        || is_partial_unused_prefix(slice)
}

/// Returns `(index, len, is_close_tag)` for the earliest close or control delimiter.
fn find_earliest_reasoning_delimiter(haystack: &str) -> Option<(usize, usize, bool)> {
    let mut best: Option<(usize, usize, bool)> = None;
    for tag in CLOSE_TAGS {
        if let Some(idx) = haystack.find(tag) {
            let replace = match best {
                None => true,
                Some((bi, bl, _)) => idx < bi || (idx == bi && tag.len() > bl),
            };
            if replace {
                best = Some((idx, tag.len(), true));
            }
        }
    }
    for ctrl in LEAKED_CONTROL_TOKENS {
        if let Some(idx) = haystack.find(ctrl) {
            let replace = match best {
                None => true,
                Some((bi, bl, _)) => idx < bi || (idx == bi && ctrl.len() > bl),
            };
            if replace {
                best = Some((idx, ctrl.len(), false));
            }
        }
    }
    if let Some(idx) = haystack.find("\u{3c}unused") {
        let unused = match_unused_token(&haystack[idx..]);
        if let Some(len) = unused {
            let replace = match best {
                None => true,
                Some((bi, bl, _)) => idx < bi || (idx == bi && len > bl),
            };
            if replace {
                best = Some((idx, len, false));
            }
        }
    }
    best
}

fn find_earliest(haystack: &str, tags: &[&str], from: usize) -> Option<(usize, usize)> {
    let mut best: Option<(usize, usize)> = None;
    for tag in tags {
        if let Some(offset) = haystack[from..].find(tag) {
            let index = from + offset;
            let replace = match best {
                None => true,
                Some((current, cur_len)) => {
                    index < current || (index == current && tag.len() > cur_len)
                }
            };
            if replace {
                best = Some((index, tag.len()));
            }
        }
    }
    best
}

fn partial_reasoning_suffix(buffer: &str) -> usize {
    let mut keep = buffer.len();
    for (index, _) in buffer.char_indices() {
        let suffix = &buffer[index..];
        if suffix.is_empty() {
            continue;
        }
        let matches = CLOSE_TAGS
            .iter()
            .chain(LEAKED_CONTROL_TOKENS.iter())
            .any(|tag| tag.len() > suffix.len() && tag.starts_with(suffix))
            || is_partial_unused_prefix(suffix);
        if matches && index < keep {
            keep = index;
        }
    }
    keep
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reassembles_a_split_emoji() {
        let mut decoder = Utf8Decoder::new();
        let mut out = String::new();
        let bytes = "a😀b".as_bytes();
        decoder.push(&bytes[..2], &mut out);
        assert_eq!(out, "a");
        // "😀" is four bytes; only its first byte arrived with "a".
        assert_eq!(decoder.pending_len(), 1);
        decoder.push(&bytes[2..], &mut out);
        assert_eq!(out, "a😀b");
        assert_eq!(decoder.pending_len(), 0);
    }

    #[test]
    fn replaces_invalid_bytes_with_a_replacement_character() {
        let mut decoder = Utf8Decoder::new();
        let mut out = String::new();
        decoder.push(&[0x61, 0xFF, 0x62], &mut out);
        assert_eq!(out, "a\u{FFFD}b");
    }

    #[test]
    fn incomplete_tail_is_reported_at_finish() {
        let mut decoder = Utf8Decoder::new();
        let mut out = String::new();
        decoder.push(&[0xE2, 0x82], &mut out);
        assert!(decoder.finish(&mut out));
        assert_eq!(out, "\u{FFFD}");
    }

    #[test]
    fn splits_reasoning_from_answer() {
        let mut splitter = TagSplitter::new();
        let first = splitter.feed("<thinking>plan", true);
        assert_eq!(first.reasoning, "plan");
        assert_eq!(first.answer, "");
        let second = splitter.feed("</thinking>Answer", true);
        assert_eq!(second.reasoning, "");
        assert_eq!(second.answer, "Answer");
    }

    #[test]
    fn holds_back_a_partial_tag() {
        let mut splitter = TagSplitter::new();
        let first = splitter.feed("Hello <thi", true);
        assert_eq!(first.answer, "Hello ");
        assert_eq!(splitter.held_len(), 4);
        let second = splitter.feed("nk>deep", true);
        assert_eq!(second.reasoning, "deep");
    }

    #[test]
    fn handles_the_long_tag_notation() {
        let mut splitter = TagSplitter::new();
        let delta = splitter.feed("<thinking>a</thinking>b", true);
        assert_eq!(delta.reasoning, "a");
        assert_eq!(delta.answer, "b");
    }

    #[test]
    fn non_streaming_releases_a_trailing_angle_bracket() {
        let mut splitter = TagSplitter::new();
        let delta = splitter.feed("a < b", false);
        assert_eq!(delta.answer, "a < b");
        assert_eq!(splitter.held_len(), 0);
    }

    #[test]
    fn empty_reasoning_block_produces_only_whitespace() {
        let mut splitter = TagSplitter::new();
        let delta = splitter.feed("<thinking>\n\n</thinking>ok", true);
        // The splitter never trims: leading whitespace inside a real reasoning
        // block can be significant. Deciding that an all-whitespace block is
        // "no reasoning" stays with the renderer (ThinkBlocks.split).
        assert!(delta.reasoning.trim().is_empty(), "{:?}", delta.reasoning);
        assert_eq!(delta.answer, "ok");
    }

    #[test]
    fn a_tag_split_across_three_pieces_is_still_found() {
        // The JNI caller must feed every piece, not only the ones containing an
        // angle bracket: "<", "thi", "nk>" only spells the tag when the middle
        // piece is delivered too.
        let mut splitter = TagSplitter::new();
        assert_eq!(splitter.feed("<", true).answer, "");
        assert_eq!(splitter.feed("thi", true).answer, "");
        let last = splitter.feed("nk>deep", true);
        assert_eq!(last.reasoning, "deep");
        assert_eq!(last.answer, "");
    }

    #[test]
    fn a_skipped_middle_piece_loses_the_tag() {
        // Negative control for the caller-side bug this pins: without "thi" the
        // splitter compares "<nk>" against the tags, does not match, and flushes
        // the bracket as ordinary answer text.
        let mut splitter = TagSplitter::new();
        assert_eq!(splitter.feed("<", true).answer, "");
        let delta = splitter.feed("nk>deep", true);
        assert_eq!(delta.reasoning, "");
        assert!(delta.answer.contains('<'), "{:?}", delta.answer);
    }

    #[test]
    fn every_piece_size_finds_the_tag() {
        // The splitter must not depend on how the caller happens to chunk the
        // stream: a real decoder hands it one token at a time, a flush hands it a
        // whole paragraph. Sweep every piece size over the same reply and require
        // identical reasoning/answer separation.
        let reply = "<thinking>deep</thinking>ok";
        for size in 1..=reply.len() {
            let mut splitter = TagSplitter::new();
            let mut reasoning = String::new();
            let mut answer = String::new();
            for piece in reply.as_bytes().chunks(size) {
                let piece = std::str::from_utf8(piece).expect("ascii");
                let delta = splitter.feed(piece, true);
                reasoning.push_str(&delta.reasoning);
                answer.push_str(&delta.answer);
            }
            assert_eq!(reasoning, "deep", "piece size {size}");
            assert_eq!(answer, "ok", "piece size {size}");
            assert_eq!(splitter.held_len(), 0, "piece size {size}");
        }
    }

    #[test]
    fn malformed_and_unfinished_tags_stay_text() {
        let mut splitter = TagSplitter::new();
        // An unfinished control tag at end of stream is answer text, not reasoning.
        let delta = splitter.feed("answer <thinking", false);
        assert_eq!(delta.reasoning, "");
        assert_eq!(delta.answer, "answer <thinking");
        // A close tag with no open block is text too.
        let mut splitter = TagSplitter::new();
        let delta = splitter.feed("a</thinking>b", false);
        assert_eq!(delta.answer, "a</thinking>b");
        assert_eq!(delta.reasoning, "");
    }

    #[test]
    fn stub_for_unused_helper_is_reachable() {
        // `find_earliest` picks the earliest of several tags.
        assert_eq!(
            find_earliest("x</thinking>y", &CLOSE_TAGS, 0),
            Some((1, 11))
        );
    }

    fn unescape_tsv(raw: &str) -> String {
        let mut out = String::with_capacity(raw.len());
        let mut chars = raw.chars();
        loop {
            let Some(c) = chars.next() else {
                break;
            };
            if c == '\\' {
                match chars.next() {
                    Some('n') => out.push('\n'),
                    Some('r') => out.push('\r'),
                    Some('t') => out.push('\t'),
                    Some('0') => {}
                    Some('\\') => out.push('\\'),
                    Some(other) => {
                        out.push('\\');
                        out.push(other);
                    }
                    None => out.push('\\'),
                }
            } else {
                out.push(c);
            }
        }
        out
    }

    #[test]
    fn matches_shared_t42_stream_vectors_across_all_byte_chunk_sizes() {
        let tsv = include_str!("../tests/fixtures/t42_stream_vectors.tsv");
        let mut count = 0usize;
        for raw_line in tsv.lines() {
            let line = raw_line.trim_end_matches('\r');
            if line.is_empty() || line.starts_with('#') {
                continue;
            }
            let cols: Vec<&str> = line.split('\t').collect();
            assert_eq!(cols.len(), 4, "malformed vector line: {line}");
            let name = cols[0];
            let input = unescape_tsv(cols[1]);
            let exp_reasoning = unescape_tsv(cols[2]);
            let exp_answer = unescape_tsv(cols[3]);

            // Verify both single-shot and arbitrary 1..N byte chunks through Utf8Decoder + TagSplitter.
            let raw_bytes = input.as_bytes();
            let max_chunk = raw_bytes.len().max(1);
            for chunk_size in 1..=max_chunk {
                let mut dec = Utf8Decoder::new();
                let mut splitter = TagSplitter::new();
                let mut reasoning = String::new();
                let mut answer = String::new();
                let mut decoded = String::new();
                for slice in raw_bytes.chunks(chunk_size) {
                    decoded.clear();
                    dec.push(slice, &mut decoded);
                    if !decoded.is_empty() {
                        let d = splitter.feed(&decoded, true);
                        reasoning.push_str(&d.reasoning);
                        answer.push_str(&d.answer);
                    }
                }
                decoded.clear();
                dec.finish(&mut decoded);
                let tail = splitter.feed(&decoded, false);
                reasoning.push_str(&tail.reasoning);
                answer.push_str(&tail.answer);

                assert_eq!(
                    reasoning, exp_reasoning,
                    "{name} (chunk={chunk_size}) reasoning"
                );
                assert_eq!(answer, exp_answer, "{name} (chunk={chunk_size}) answer");
            }
            count += 1;
        }
        assert!(count >= 15);
    }

    #[test]
    fn initial_reasoning_handles_prompt_preopened_blocks() {
        let mut splitter = TagSplitter::with_initial_reasoning(true);
        let d1 = splitter.feed("thinking first</think>Final answer", false);
        assert_eq!(d1.reasoning, "thinking first");
        assert_eq!(d1.answer, "Final answer");
        assert!(d1.closed);
    }

    #[test]
    fn repeated_blocks_and_long_stream_remain_lossless() {
        let mut full = String::new();
        let mut expected_r = String::new();
        let mut expected_a = String::new();
        for idx in 0..40 {
            full.push_str("<think>step ");
            full.push_str(&idx.to_string());
            full.push_str("</think>paragraph ");
            full.push_str(&idx.to_string());
            full.push('\n');
            expected_r.push_str("step ");
            expected_r.push_str(&idx.to_string());
            expected_a.push_str("paragraph ");
            expected_a.push_str(&idx.to_string());
            expected_a.push('\n');
        }
        let mut splitter = TagSplitter::new();
        let mut got_r = String::new();
        let mut got_a = String::new();
        for chunk in full.as_bytes().chunks(7) {
            let s = std::str::from_utf8(chunk).expect("ascii");
            let d = splitter.feed(s, true);
            got_r.push_str(&d.reasoning);
            got_a.push_str(&d.answer);
        }
        let tail = splitter.feed("", false);
        got_r.push_str(&tail.reasoning);
        got_a.push_str(&tail.answer);
        assert_eq!(got_r, expected_r);
        assert_eq!(got_a, expected_a);
    }
}
