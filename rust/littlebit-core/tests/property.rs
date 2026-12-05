//! Deterministic property and fuzz-style tests for the policy core (T44/T49).
//!
//! The crate takes no third-party test dependencies, so randomness comes from a
//! seeded xorshift generator: every run is reproducible and a failure can be
//! replayed from the printed corpus. These tests assert invariants, not
//! examples, which is the part the example-based unit tests cannot cover:
//!
//! * a UTF-8 chunk boundary never changes the decoded text and never invents a
//!   replacement character for valid input;
//! * splitting a streamed response at any boundary produces exactly the same
//!   reasoning/answer text as one feed;
//! * arbitrary bytes, including plausible GGUF prefixes, never panic the
//!   validator (fuzz-lite, bounded so it stays fast in CI);
//! * the arbiter never exceeds its open-operation budget and is Idle exactly
//!   when nothing is open;
//! * ownership never reports two holders and `has_holder` always agrees with
//!   `owns()` for every lease in play;
//! * percentile/median results stay inside the observed range, are observed
//!   samples, and never decrease as `p` grows.

use littlebit_core::{bench, model, scheduler, stream};

struct Rng(u64);

impl Rng {
    fn new(seed: u64) -> Self {
        Self(seed | 1)
    }

    fn next(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }

    fn below(&mut self, n: u64) -> u64 {
        debug_assert!(n > 0);
        self.next() % n
    }
}

const SEED: u64 = 0x5EED_1234_ABCD_0001;

#[test]
fn utf8_decoder_is_chunk_boundary_independent() {
    let texts = [
        "",
        "a",
        "héllo — 世界 🚀",
        "👨‍👩‍👧‍👦 family",
        "combining e\u{301}",
        "ascii only",
    ];
    for text in texts {
        let bytes = text.as_bytes();
        for split in 0..=bytes.len() {
            if !text.is_char_boundary(split) {
                continue;
            }
            let mut decoder = stream::Utf8Decoder::new();
            let mut out = String::new();
            decoder.push(&bytes[..split], &mut out);
            decoder.push(&bytes[split..], &mut out);
            assert!(
                !decoder.finish(&mut out),
                "valid input left a pending tail: {text:?} split at {split}"
            );
            assert_eq!(out, text, "split at {split} changed the decoded text");
            assert!(
                !out.contains('\u{FFFD}'),
                "valid input produced a replacement character: {text:?} split at {split}"
            );
        }
        // Byte-at-a-time must produce the same text: models stream byte pieces.
        let mut decoder = stream::Utf8Decoder::new();
        let mut out = String::new();
        for byte in bytes {
            decoder.push(std::slice::from_ref(byte), &mut out);
        }
        assert!(!decoder.finish(&mut out));
        assert_eq!(out, text);
    }
}

fn split_chunks(chunks: &[&str]) -> (String, String) {
    let mut splitter = stream::TagSplitter::new();
    let mut reasoning = String::new();
    let mut answer = String::new();
    for (index, chunk) in chunks.iter().enumerate() {
        let last = index + 1 == chunks.len();
        let delta = splitter.feed(chunk, !last);
        reasoning.push_str(&delta.reasoning);
        answer.push_str(&delta.answer);
    }
    (reasoning, answer)
}

#[test]
fn tag_splitter_is_chunk_boundary_independent() {
    let corpus = [
        "plain answer with no tags",
        "step one and done",
        "before  after",
        "emoji 🚀 and accents é",
        "unclosed <thi",
        "a < b and c > d",
        "\u{3c}think\u{3e}reason\u{3c}/think\u{3e}answer",
        "pre \u{3c}|im_end|\u{3e} post",
    ];
    for text in corpus {
        let whole = split_chunks(&[text]);
        for split in 0..=text.len() {
            if !text.is_char_boundary(split) {
                continue;
            }
            let head = &text[..split];
            let tail = &text[split..];
            assert_eq!(
                split_chunks(&[head, tail]),
                whole,
                "split at {split} changed {text:?}"
            );
        }
        let chars: Vec<String> = text.chars().map(String::from).collect();
        let per_char: Vec<&str> = chars.iter().map(String::as_str).collect();
        assert_eq!(
            split_chunks(&per_char),
            whole,
            "per-character feed changed {text:?}"
        );
    }
}

#[test]
fn gguf_validation_never_panics_on_arbitrary_bytes() {
    let mut rng = Rng::new(SEED ^ 0x1111);
    for _ in 0..5_000 {
        let len = rng.below(512) as usize;
        let mut buffer = vec![0u8; len];
        for byte in &mut buffer {
            *byte = rng.next() as u8;
        }
        let _ = model::validate(&buffer);
        let _ = model::validate_window(&buffer, rng.next());
    }
    // A plausible prefix drives the parser past the magic/version check, which
    // is where unchecked length arithmetic would show up.
    for _ in 0..2_000 {
        let mut buffer = Vec::with_capacity(64);
        buffer.extend_from_slice(b"GGUF");
        buffer.extend_from_slice(&2u32.to_le_bytes());
        for _ in 0..rng.below(12) {
            buffer.extend_from_slice(&(rng.next() as u32).to_le_bytes());
        }
        let _ = model::validate_window(&buffer, rng.next());
    }
}

#[test]
fn arbiter_bounds_hold_under_random_operations() {
    const PHASES: [scheduler::Phase; 4] = [
        scheduler::Phase::Loading,
        scheduler::Phase::Prefill,
        scheduler::Phase::Decode,
        scheduler::Phase::Unloading,
    ];
    let mut rng = Rng::new(SEED ^ 0x2222);
    let mut arbiter = scheduler::Arbiter::new(2);
    for _ in 0..20_000 {
        let generation = 1 + rng.below(32);
        match rng.below(3) {
            0 => {
                let _ = arbiter.begin(generation, PHASES[rng.below(4) as usize]);
            }
            1 => {
                let before = arbiter.open_operations();
                let released = arbiter.end(generation);
                let after = arbiter.open_operations();
                assert!(after <= before, "end() increased the open count");
                if !released {
                    assert_eq!(before, after, "a stale end must not release anything");
                }
            }
            _ => {
                let _ = arbiter.request_stop(generation);
            }
        }
        assert!(
            arbiter.open_operations() <= 2,
            "open operations exceeded the arbiter budget"
        );
        assert_eq!(
            arbiter.open_operations() == 0,
            arbiter.phase() == scheduler::Phase::Idle,
            "phase and open count disagree"
        );
    }
}

#[test]
fn ownership_exclusion_holds_under_random_operations() {
    let mut rng = Rng::new(SEED ^ 0x3333);
    let mut ownership = scheduler::Ownership::new();
    let mut open_uses = [[0u32; 2]; 2];
    for _ in 0..20_000 {
        let engine = rng.below(2) as u32;
        let token_a = rng.below(2) == 0;
        let token: &[u8] = if token_a { b"a" } else { b"b" };
        let slot = if token_a { 0 } else { 1 };
        match rng.below(4) {
            0 => {
                let _ = ownership.acquire(engine, token);
            }
            1 => {
                if ownership.release(engine, token) {
                    assert!(
                        !ownership.state().has_holder,
                        "a successful release left a holder"
                    );
                }
            }
            2 => {
                if ownership.begin_use(engine, token) {
                    open_uses[engine as usize][slot] += 1;
                }
            }
            _ => {
                if open_uses[engine as usize][slot] > 0 && ownership.end_use(engine, token) {
                    open_uses[engine as usize][slot] -= 1;
                }
            }
        }
        let holders = ownership.owns(0, b"a")
            || ownership.owns(0, b"b")
            || ownership.owns(1, b"a")
            || ownership.owns(1, b"b");
        assert_eq!(
            ownership.state().has_holder,
            holders,
            "has_holder disagrees with owns()"
        );
        assert!(
            !(ownership.owns(0, b"a") && ownership.owns(0, b"b")),
            "two leases held the same engine"
        );
        assert!(
            !(ownership.owns(0, b"a") && ownership.owns(1, b"a")),
            "one lease held two engines"
        );
    }
}

#[test]
fn percentile_order_and_bounds_hold_on_random_samples() {
    let mut rng = Rng::new(SEED ^ 0x4444);
    for _ in 0..500 {
        let len = 1 + rng.below(64) as usize;
        let values: Vec<u64> = (0..len).map(|_| rng.next() % 1_000_000).collect();
        let minimum = *values.iter().min().expect("non-empty");
        let maximum = *values.iter().max().expect("non-empty");

        let median = bench::median(&values).expect("non-empty input has a median");
        assert!(median >= minimum && median <= maximum);
        assert!(values.contains(&median), "median is not an observed sample");

        assert_eq!(bench::percentile(&values, 1), Some(minimum));
        assert_eq!(bench::percentile(&values, 100), Some(maximum));
        let mut previous = minimum;
        for p in 1..=100 {
            let value = bench::percentile(&values, p).expect("non-empty input has a percentile");
            assert!(value >= previous, "percentile({p}) went backwards");
            previous = value;
        }
    }
}

#[test]
fn score_refuses_incomplete_runs_and_prefers_faster_decode() {
    let no_decode = bench::Sample {
        ttft_micros: 1,
        decode_micros_per_token: 0,
        peak_rss_mib: 1,
        thermal_level: 0,
    };
    assert_eq!(bench::score(&no_decode), None);

    let no_ttft = bench::Sample {
        ttft_micros: 0,
        decode_micros_per_token: 1,
        peak_rss_mib: 1,
        thermal_level: 0,
    };
    assert_eq!(bench::score(&no_ttft), None);

    let slow = bench::Sample {
        ttft_micros: 100_000,
        decode_micros_per_token: 40_000,
        peak_rss_mib: 2_000,
        thermal_level: 0,
    };
    let fast = bench::Sample {
        ttft_micros: 100_000,
        decode_micros_per_token: 20_000,
        peak_rss_mib: 2_000,
        thermal_level: 0,
    };
    assert!(bench::score(&fast).unwrap() < bench::score(&slow).unwrap());
}
