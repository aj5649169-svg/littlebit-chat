//! Benchmark statistics and candidate-profile scoring (workstream T48).
//!
//! The app measures prefill/decode for a handful of candidate settings and has
//! to pick one without pretending a single run is evidence. This module keeps
//! the arithmetic honest: medians and p95 over real samples, a score that is
//! dominated by sustained decode throughput but refuses a profile that ran out
//! of memory, and no comparison across differing quantizations.

/// One measured run. All durations are integer microseconds so there is no
/// floating-point drift between platforms.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Sample {
    pub ttft_micros: u64,
    pub decode_micros_per_token: u64,
    pub peak_rss_mib: u64,
    /// Android thermal status observed at the end of the run (0..=6).
    pub thermal_level: u8,
}

impl Sample {
    fn is_valid(&self) -> bool {
        self.decode_micros_per_token > 0 && self.ttft_micros > 0
    }
}

/// Median of `values` (lower middle for an even count). `None` when empty.
pub fn median(values: &[u64]) -> Option<u64> {
    let mut sorted = values.to_vec();
    sorted.sort_unstable();
    let len = sorted.len();
    if len == 0 {
        return None;
    }
    Some(sorted[(len - 1) / 2])
}

/// Nearest-rank percentile, `p` in 1..=100.
pub fn percentile(values: &[u64], p: u32) -> Option<u64> {
    if values.is_empty() {
        return None;
    }
    let mut sorted = values.to_vec();
    sorted.sort_unstable();
    let p = p.clamp(1, 100) as usize;
    let rank = (p * sorted.len()).div_ceil(100);
    sorted.get(rank.saturating_sub(1)).copied()
}

/// Score for one sample; **lower is better**.
///
/// Decode dominates because it is what the user feels for the length of the
/// answer; TTFT is weighted as roughly 128 tokens of decode. Memory is a mild
/// tie-breaker so a slightly faster profile that sits at the OOM edge loses.
/// Returns `None` for a sample that did not complete.
pub fn score(sample: &Sample) -> Option<u64> {
    if !sample.is_valid() {
        return None;
    }
    let decode = sample.decode_micros_per_token.saturating_mul(1_000);
    let ttft = sample.ttft_micros.saturating_mul(128) / 1_000;
    let memory = sample.peak_rss_mib.saturating_mul(2);
    let thermal = u64::from(sample.thermal_level).saturating_mul(500);
    Some(
        decode
            .saturating_add(ttft)
            .saturating_add(memory)
            .saturating_add(thermal),
    )
}

/// Index of the best sample, ignoring incomplete runs.
pub fn best(samples: &[Sample]) -> Option<usize> {
    samples
        .iter()
        .enumerate()
        .filter_map(|(index, sample)| score(sample).map(|value| (index, value)))
        .min_by_key(|(index, value)| (*value, *index))
        .map(|(index, _)| index)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn median_handles_even_and_odd_counts() {
        assert_eq!(median(&[]), None);
        assert_eq!(median(&[9]), Some(9));
        assert_eq!(median(&[3, 1, 2]), Some(2));
        assert_eq!(median(&[4, 1, 3, 2]), Some(2));
    }

    #[test]
    fn p95_is_the_nearest_rank() {
        let values: Vec<u64> = (1..=100).collect();
        assert_eq!(percentile(&values, 95), Some(95));
        assert_eq!(percentile(&values, 100), Some(100));
        assert_eq!(percentile(&values, 1), Some(1));
        assert_eq!(percentile(&[], 95), None);
    }

    #[test]
    fn faster_decode_wins() {
        let slow = Sample {
            ttft_micros: 100_000,
            decode_micros_per_token: 40_000,
            peak_rss_mib: 3_000,
            thermal_level: 0,
        };
        let fast = Sample {
            ttft_micros: 120_000,
            decode_micros_per_token: 20_000,
            peak_rss_mib: 3_100,
            thermal_level: 0,
        };
        let samples = [slow, fast];
        assert_eq!(best(&samples), Some(1));
    }

    #[test]
    fn incomplete_runs_are_not_candidates() {
        let bad = Sample {
            ttft_micros: 0,
            decode_micros_per_token: 0,
            peak_rss_mib: 0,
            thermal_level: 0,
        };
        assert_eq!(score(&bad), None);
        assert_eq!(best(&[bad]), None);
    }

    #[test]
    fn a_thermally_throttled_run_loses_a_close_race() {
        let cool = Sample {
            ttft_micros: 100_000,
            decode_micros_per_token: 20_000,
            peak_rss_mib: 3_000,
            thermal_level: 0,
        };
        let hot = Sample {
            ttft_micros: 100_000,
            decode_micros_per_token: 19_000,
            peak_rss_mib: 3_000,
            thermal_level: 3,
        };
        assert_eq!(best(&[hot, cool]), Some(0));
    }
}
