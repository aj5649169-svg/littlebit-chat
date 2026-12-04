//! Memory accounting and the pre-load gate (workstream T45).
//!
//! Mirrors the calibrated Kotlin `RamBudgetEstimator` numbers so the two cannot
//! drift: weights are mapped and repacked (~15% growth), the KV cache is fully
//! reserved when the context is created, and a Vulkan session adds driver and
//! staging buffers. Everything saturates instead of overflowing.

/// KV-cache geometry read from GGUF metadata.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct KvGeometry {
    pub layers: u32,
    pub kv_heads: u32,
    pub head_dim: u32,
    pub context: u32,
    /// Q8_0 KV instead of F16.
    pub q8: bool,
}

/// Component breakdown, so the UI can explain a refusal instead of showing one
/// opaque number.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Budget {
    pub weights_bytes: u64,
    pub kv_bytes: u64,
    pub scratch_bytes: u64,
    pub total_bytes: u64,
}

/// Weights grow by this factor once the loader repacks tensors.
pub const WEIGHT_OVERHEAD_PERCENT: u64 = 115;
/// Vulkan driver, command buffers and staging for a fully offloaded model.
pub const VULKAN_OVERHEAD_BYTES: u64 = 320 * 1024 * 1024;
/// Activation/scratch allowance that does not scale with the model file.
pub const SCRATCH_BYTES: u64 = 96 * 1024 * 1024;
/// Bytes per KV element for F16.
pub const KV_ELEMENT_F16: u64 = 2;
/// Q8_0 blocks: 32 values plus one f16 scale, i.e. 34 bytes per 32 values.
pub const Q8_BLOCK_VALUES: u64 = 32;
pub const Q8_BLOCK_BYTES: u64 = 34;

/// KV cache bytes for a geometry.
///
/// `2` covers both K and V tensors. Q8_0 stores one f16 scale per 32 values, so
/// it costs 34/32 of a byte per element.
pub fn kv_bytes(geometry: KvGeometry) -> u64 {
    let elements = (geometry.layers as u64)
        .saturating_mul(geometry.kv_heads as u64)
        .saturating_mul(geometry.head_dim as u64)
        .saturating_mul(geometry.context as u64)
        .saturating_mul(2);
    if geometry.q8 {
        elements.saturating_mul(Q8_BLOCK_BYTES) / Q8_BLOCK_VALUES
    } else {
        elements.saturating_mul(KV_ELEMENT_F16)
    }
}

/// Full pre-load estimate.
pub fn estimate(model_file_bytes: u64, geometry: KvGeometry, use_vulkan: bool) -> Budget {
    let weights = model_file_bytes.saturating_mul(WEIGHT_OVERHEAD_PERCENT) / 100;
    let kv = kv_bytes(geometry);
    let scratch = SCRATCH_BYTES.saturating_add(if use_vulkan { VULKAN_OVERHEAD_BYTES } else { 0 });
    Budget {
        weights_bytes: weights,
        kv_bytes: kv,
        scratch_bytes: scratch,
        total_bytes: weights.saturating_add(kv).saturating_add(scratch),
    }
}

/// Pre-load decision.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Gate {
    Safe,
    WarnNearLimit,
    BlockCriticalOom,
}

/// Classifies a budget against physical RAM.
///
/// Unknown RAM (`total_mib == 0`, e.g. a stripped test image) is never treated as
/// critical: refusing every load because the number is missing is worse than the
/// risk it guards.
pub fn load_gate(total_mib: u64, budget: Budget) -> Gate {
    if total_mib == 0 {
        return Gate::Safe;
    }
    let total = total_mib.saturating_mul(1024 * 1024);
    if budget.total_bytes >= total {
        return Gate::BlockCriticalOom;
    }
    // 62% tight, 75% dangerous — the values calibrated on-device in v1.3.1.
    let tight = budget.total_bytes.saturating_mul(100) > total.saturating_mul(62);
    let danger = budget.total_bytes.saturating_mul(100) > total.saturating_mul(75);
    if danger || tight {
        Gate::WarnNearLimit
    } else {
        Gate::Safe
    }
}

/// Largest power-of-two context at or below `requested` whose estimate fits
/// `safe_headroom_bytes`. Floors at 512 tokens.
pub fn safe_context(
    model_file_bytes: u64,
    geometry: KvGeometry,
    requested: u32,
    use_vulkan: bool,
    safe_headroom_bytes: u64,
) -> u32 {
    let mut candidate = requested.clamp(512, 32_768);
    while candidate > 512 {
        let mut probe = geometry;
        probe.context = candidate;
        if estimate(model_file_bytes, probe, use_vulkan).total_bytes <= safe_headroom_bytes {
            return candidate;
        }
        candidate /= 2;
    }
    candidate.max(512)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn geom() -> KvGeometry {
        KvGeometry {
            layers: 32,
            kv_heads: 8,
            head_dim: 128,
            context: 4096,
            q8: false,
        }
    }

    #[test]
    fn kv_cache_is_two_tensors_of_layers_heads_dim_context() {
        // 32 * 8 * 128 * 4096 * 2 elements * 2 bytes = 512 MiB
        assert_eq!(kv_bytes(geom()), 512 * 1024 * 1024);
    }

    #[test]
    fn q8_kv_is_about_half_of_f16() {
        let mut g = geom();
        g.q8 = true;
        let q8 = kv_bytes(g);
        let f16 = kv_bytes(geom());
        assert!(q8 < f16 * 3 / 5, "q8={q8} f16={f16}");
        assert!(
            q8 > f16 / 2,
            "Q8_0 carries a scale per 32 values, so it is above half"
        );
    }

    #[test]
    fn estimate_includes_overhead_vulkan_and_scratch() {
        let b = estimate(1024 * 1024 * 1024, geom(), true);
        assert_eq!(b.weights_bytes, 1024 * 1024 * 1024 * 115 / 100);
        assert_eq!(b.scratch_bytes, SCRATCH_BYTES + VULKAN_OVERHEAD_BYTES);
        assert_eq!(
            b.total_bytes,
            b.weights_bytes + b.kv_bytes + b.scratch_bytes
        );
    }

    #[test]
    fn unknown_ram_is_never_critical() {
        assert_eq!(
            load_gate(
                0,
                Budget {
                    total_bytes: u64::MAX / 2,
                    ..Budget::default()
                }
            ),
            Gate::Safe
        );
    }

    #[test]
    fn a_budget_above_physical_ram_is_blocked() {
        let budget = Budget {
            total_bytes: 9 * 1024 * 1024 * 1024,
            ..Budget::default()
        };
        assert_eq!(load_gate(8_192, budget), Gate::BlockCriticalOom);
    }

    #[test]
    fn safe_context_halves_until_it_fits() {
        let b = estimate(4 * 1024 * 1024 * 1024, geom(), true);
        let ctx = safe_context(
            4 * 1024 * 1024 * 1024,
            geom(),
            8192,
            true,
            b.total_bytes / 2,
        );
        assert!(ctx < 8192);
        assert!(ctx >= 512);
    }

    #[test]
    fn saturating_arithmetic_does_not_overflow() {
        let huge = KvGeometry {
            layers: u32::MAX,
            kv_heads: u32::MAX,
            head_dim: u32::MAX,
            context: u32::MAX,
            q8: false,
        };
        assert!(kv_bytes(huge) > 0);
        let b = estimate(u64::MAX, huge, true);
        assert!(b.total_bytes >= b.weights_bytes);
    }
}
