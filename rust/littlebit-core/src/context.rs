//! Context-window arithmetic (workstream T43).
//!
//! The engine counts tokens with the model's own tokenizer; Kotlin passes those
//! counts here. This module only decides how the window is divided, so a long
//! chat degrades predictably instead of silently dropping the user's current
//! turn. Nothing here deletes history: the caller is told how much overflow
//! exists and how much history fits, and the UI can surface that.

/// How a context window is divided for one request.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct WindowPlan {
    /// System prompt + template + the current user turn. Always preserved.
    pub prompt: u32,
    /// Pinned notes contributed from the active lorebook.
    pub notes: u32,
    /// History that still fits.
    pub history: u32,
    /// Tokens reserved for the model's answer.
    pub output: u32,
    /// Tokens that had to be left out of the oldest history.
    pub overflow: u32,
    /// Everything the prompt will actually occupy.
    pub used: u32,
}

/// Smallest useful answer reserve; a smaller value truncates replies mid-word.
pub const MIN_OUTPUT_RESERVE: u32 = 128;
/// Notes may never take more than this share of the free window (1/4).
pub const NOTES_SHARE_DIVISOR: u32 = 4;

/// Divide `window` tokens.
///
/// `prompt` and `output` are protected even when they alone exceed the window:
/// the caller then gets `overflow == 0` and `used > window`, which is the honest
/// signal that the request cannot fit rather than a silent truncation.
pub fn plan(window: u32, prompt: u32, notes: u32, output_reserve: u32, history: u32) -> WindowPlan {
    let output = output_reserve.clamp(MIN_OUTPUT_RESERVE, (window / 2).max(MIN_OUTPUT_RESERVE));

    let protected = prompt.saturating_add(output);
    if protected >= window {
        return WindowPlan {
            prompt,
            notes: 0,
            history: 0,
            output,
            overflow: history,
            used: protected,
        };
    }

    let free = window - protected;
    let notes_cap = free / NOTES_SHARE_DIVISOR;
    let notes_kept = notes.min(notes_cap);
    let after_notes = free - notes_kept;
    let history_kept = history.min(after_notes);
    let overflow = history - history_kept;

    WindowPlan {
        prompt,
        notes: notes_kept,
        history: history_kept,
        output,
        overflow,
        used: prompt
            .saturating_add(notes_kept)
            .saturating_add(history_kept)
            .saturating_add(output),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keeps_the_current_turn_and_the_answer_reserve() {
        let p = plan(4096, 900, 200, 512, 4000);
        assert_eq!(p.prompt, 900);
        assert_eq!(p.output, 512);
        assert_eq!(p.history, 4096 - 900 - 512 - 200);
        assert!(p.overflow > 0);
        assert_eq!(p.used, 4096);
    }

    #[test]
    fn notes_are_capped_at_a_quarter_of_the_free_window() {
        let p = plan(4096, 100, 5_000, 256, 0);
        assert_eq!(p.notes, (4096 - 100 - 256) / 4);
    }

    #[test]
    fn oversized_prompt_reports_used_above_window_instead_of_dropping_it() {
        let p = plan(1024, 1_200, 100, 512, 50);
        assert_eq!(p.history, 0);
        assert_eq!(p.notes, 0);
        assert!(p.used > 1024);
        assert_eq!(p.overflow, 50);
    }

    #[test]
    fn output_reserve_is_bounded() {
        assert_eq!(plan(4096, 0, 0, 0, 0).output, MIN_OUTPUT_RESERVE);
        assert_eq!(plan(4096, 0, 0, 99_999, 0).output, 2048);
    }

    #[test]
    fn empty_history_has_no_overflow() {
        let p = plan(8192, 300, 0, 256, 0);
        assert_eq!(p.overflow, 0);
        assert_eq!(p.history, 0);
    }

    #[test]
    fn matches_shared_t43_context_vectors() {
        let csv = include_str!("../tests/fixtures/t43_context_vectors.csv");
        let mut checked = 0usize;
        for line in csv.lines() {
            let trimmed = line.trim();
            if trimmed.is_empty() || trimmed.starts_with('#') {
                continue;
            }
            let cols: Vec<&str> = trimmed.split(',').collect();
            assert_eq!(cols.len(), 11, "malformed context vector: {trimmed}");
            let name = cols[0];
            let window: u32 = cols[1].parse().unwrap();
            let prompt: u32 = cols[2].parse().unwrap();
            let notes: u32 = cols[3].parse().unwrap();
            let history: u32 = cols[4].parse().unwrap();
            let reserve = (window / 4).min(256);
            let got = plan(window, prompt, notes, reserve, history);
            assert_eq!(got.prompt, cols[5].parse::<u32>().unwrap(), "{name} prompt");
            assert_eq!(got.notes, cols[6].parse::<u32>().unwrap(), "{name} notes");
            assert_eq!(
                got.history,
                cols[7].parse::<u32>().unwrap(),
                "{name} history"
            );
            assert_eq!(got.output, cols[8].parse::<u32>().unwrap(), "{name} output");
            assert_eq!(
                got.overflow,
                cols[9].parse::<u32>().unwrap(),
                "{name} overflow"
            );
            assert_eq!(got.used, cols[10].parse::<u32>().unwrap(), "{name} used");
            checked += 1;
        }
        assert!(checked >= 5);
    }
}
