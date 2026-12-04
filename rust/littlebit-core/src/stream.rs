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
// survives text tooling that eats angle brackets, and the long and short
// notations must parse identically. The byte values are what matter.
const SHORT_OPEN: &str = "\u{3c}think\u{3e}";
const SHORT_CLOSE: &str = "\u{3c}/think\u{3e}";
const LONG_OPEN: &str = "\u{3c}thinking\u{3e}";
const LONG_CLOSE: &str = "\u{3c}/thinking\u{3e}";

/// Opening tags, long and short notation.
const OPEN_TAGS: [&str; 2] = [LONG_OPEN, SHORT_OPEN];
const CLOSE_TAGS: [&str; 2] = [LONG_CLOSE, SHORT_CLOSE];

/// Text produced by one [`TagSplitter::feed`] call.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Delta {
    pub reasoning: String,
    pub answer: String,
}

impl Delta {
    pub fn is_empty(&self) -> bool {
        self.reasoning.is_empty() && self.answer.is_empty()
    }
}

/// Splits a streamed response into reasoning and answer segments.
#[derive(Debug, Default)]
pub struct TagSplitter {
    buffer: String,
    in_reasoning: bool,
}

impl TagSplitter {
    pub fn new() -> Self {
        Self::default()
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
            let (tags, is_open) = if self.in_reasoning {
                (&CLOSE_TAGS[..], false)
            } else {
                (&OPEN_TAGS[..], true)
            };
            let hit = find_earliest(&self.buffer, tags, 0);
            match hit {
                Some((index, tag_len)) => {
                    let before = self.buffer[..index].to_string();
                    if self.in_reasoning {
                        out.reasoning.push_str(&before);
                    } else {
                        out.answer.push_str(&before);
                    }
                    self.buffer = self.buffer[index + tag_len..].to_string();
                    self.in_reasoning = is_open;
                }
                None => {
                    let keep = if streaming {
                        partial_suffix(&self.buffer, tags)
                    } else {
                        self.buffer.len()
                    };
                    let emit = &self.buffer[..keep];
                    if self.in_reasoning {
                        out.reasoning.push_str(emit);
                    } else {
                        out.answer.push_str(emit);
                    }
                    self.buffer = self.buffer[keep..].to_string();
                    return out;
                }
            }
        }
    }
}

fn find_earliest(haystack: &str, tags: &[&str], from: usize) -> Option<(usize, usize)> {
    let mut best: Option<(usize, usize)> = None;
    for tag in tags {
        if let Some(offset) = haystack[from..].find(tag) {
            let index = from + offset;
            if best.is_none_or(|(current, _)| index < current) {
                best = Some((index, tag.len()));
            }
        }
    }
    best
}

/// Byte index from which the buffer could still become a complete tag.
fn partial_suffix(buffer: &str, tags: &[&str]) -> usize {
    let mut keep = buffer.len();
    for (index, _) in buffer.char_indices() {
        let suffix = &buffer[index..];
        if suffix.is_empty() {
            continue;
        }
        if tags
            .iter()
            .any(|tag| tag.len() > suffix.len() && tag.starts_with(suffix))
            && index < keep
        {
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
}
