//! Hardware-adaptive inference planning (workstream T41).
//!
//! The Kotlin layer collects facts it can only get from Android
//! (`HardwareFacts`): core topology, RAM, Vulkan availability and the thermal
//! status the platform reports. This module turns those facts plus the user's
//! requested settings into one *effective* plan. It never invents capabilities:
//! without a working Vulkan device it returns zero GPU layers, and on a device
//! reporting no topology it assumes a conservative single core.

/// Device facts gathered by the Android layer.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct DeviceFacts {
    /// Performance ("big") cores reported by the kernel topology.
    pub big_cores: u32,
    /// Efficiency ("little") cores.
    pub little_cores: u32,
    /// Physical RAM in MiB (0 = unknown).
    pub total_ram_mib: u64,
    /// Currently available RAM in MiB (0 = unknown).
    pub available_ram_mib: u64,
    /// True only when a usable Vulkan device and driver were enumerated.
    pub vulkan: bool,
    /// Android thermal status: 0 none, 1 warm, 2 severe (or worse).
    pub thermal: u8,
}

impl DeviceFacts {
    /// Total logical cores, never zero.
    pub fn cores(&self) -> u32 {
        self.big_cores.saturating_add(self.little_cores).max(1)
    }

    /// True when RAM was measured and is below the low-RAM threshold.
    pub fn low_ram(&self) -> bool {
        self.total_ram_mib > 0 && self.total_ram_mib < LOW_RAM_MIB
    }

    /// True when either physical RAM is small or runtime available RAM dropped
    /// into memory pressure.
    pub fn memory_pressured(&self) -> bool {
        self.low_ram() || (self.available_ram_mib > 0 && self.available_ram_mib < LOW_AVAIL_RAM_MIB)
    }

    /// True when the platform reports throttling that warrants backing off.
    pub fn throttled(&self) -> bool {
        self.thermal >= 2
    }
}

/// Settings the user asked for. Zero (or negative, for `gpu_layers`) means
/// "let the policy decide".
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Requested {
    pub threads: u32,
    pub batch: u32,
    pub gpu_layers: i32,
    pub flash_attention: bool,
    pub kv_q8: bool,
}

/// The plan actually handed to the native engine.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct InferencePlan {
    pub threads: u32,
    /// Prefill can use the decode thread count as well; kept separate so a
    /// future engine bump can split them without another ABI change.
    pub prefill_threads: u32,
    pub batch: u32,
    pub micro_batch: u32,
    pub gpu_layers: i32,
    pub flash_attention: bool,
    pub use_mmap: bool,
    pub kv_q8: bool,
    /// Why the plan differs from the request: stable machine-readable codes.
    pub notes: PlanNotes,
}

/// Bit flags explaining every deviation from the request. A UI can show these
/// without re-deriving the policy, and tests can assert them exactly.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct PlanNotes(pub u32);

impl PlanNotes {
    pub const THREADS_CLAMPED: u32 = 1 << 0;
    pub const BATCH_CLAMPED: u32 = 1 << 1;
    pub const LOW_RAM_BACKOFF: u32 = 1 << 2;
    pub const THERMAL_BACKOFF: u32 = 1 << 3;
    pub const GPU_DISABLED_NO_VULKAN: u32 = 1 << 4;
    pub const GPU_REDUCED_FOR_RAM: u32 = 1 << 5;
    pub const MMAP_DISABLED_LOW_RAM: u32 = 1 << 6;

    pub fn has(self, flag: u32) -> bool {
        self.0 & flag != 0
    }

    fn set(&mut self, flag: u32) {
        self.0 |= flag;
    }
}

/// Upper bound on worker threads. Matches the Advanced Settings range.
pub const MAX_THREADS: u32 = 8;
/// Smallest batch worth submitting; below this prefill calls dominate.
pub const MIN_BATCH: u32 = 64;
/// Largest batch the patched engine accepts for a phone-sized context.
pub const MAX_BATCH: u32 = 1024;
/// Total RAM below which the plan backs off.
pub const LOW_RAM_MIB: u64 = 3072;
/// Available RAM below which dynamic memory-pressure back-off triggers.
pub const LOW_AVAIL_RAM_MIB: u64 = 1536;
/// Micro-batch stays small so a long prompt cannot spike the activation buffer.
pub const MAX_MICRO_BATCH: u32 = 128;

/// Derive the effective plan.
///
/// `model_mib` is the on-disk model size, used only to decide whether a full
/// GPU offload would exhaust available memory.
pub fn plan(facts: DeviceFacts, requested: Requested, model_mib: u64) -> InferencePlan {
    // An unmeasured device is not evidence of a small one: apply no policy at
    // all rather than clamping a user's choice on a guess.
    if facts.cores() < 2 || facts.total_ram_mib == 0 {
        return passthrough(requested);
    }
    let mut notes = PlanNotes::default();
    let cores = facts.cores();

    // Leave one core for the UI/render thread on any multi-core device; never
    // ask for more workers than there are cores.
    let usable = if cores >= 4 { cores - 1 } else { cores };
    let ceiling = usable.clamp(1, MAX_THREADS);

    // Heterogeneous big.LITTLE SoCs stall memory-bound decode across slow
    // little cores; default automatic decode threads to performance cores while
    // allowing compute-bound prefill to use the full usable core ceiling when cool.
    let auto_decode = if facts.big_cores >= 2 && facts.little_cores > 0 {
        facts.big_cores.min(ceiling)
    } else {
        ceiling
    };
    let requested_threads = if requested.threads == 0 {
        auto_decode
    } else {
        requested.threads
    };
    let mut threads = requested_threads.clamp(1, ceiling);
    if threads != requested_threads {
        notes.set(PlanNotes::THREADS_CLAMPED);
    }

    let requested_batch = if requested.batch == 0 {
        512
    } else {
        requested.batch
    };
    let mut batch = requested_batch.clamp(MIN_BATCH, MAX_BATCH);
    if batch != requested_batch {
        notes.set(PlanNotes::BATCH_CLAMPED);
    }

    let low_total_ram = facts.low_ram();
    let memory_pressured = facts.memory_pressured();
    if memory_pressured {
        notes.set(PlanNotes::LOW_RAM_BACKOFF);
        batch = (batch / 2).max(MIN_BATCH);
    }

    let mut micro_batch = batch.min(if memory_pressured {
        64
    } else {
        MAX_MICRO_BATCH
    });
    let mut prefill_threads = if facts.thermal == 0 && !memory_pressured {
        ceiling.max(threads)
    } else {
        threads
    };

    if facts.thermal == 1 {
        notes.set(PlanNotes::THERMAL_BACKOFF);
        let warm_cap = facts.big_cores.clamp(2, 4);
        if threads > warm_cap {
            threads = warm_cap;
        }
        prefill_threads = threads;
        batch = batch.min(256);
        micro_batch = micro_batch.min(64).min(batch);
    } else if facts.throttled() {
        notes.set(PlanNotes::THERMAL_BACKOFF);
        if threads > 2 {
            threads = (threads / 2).max(2);
        }
        if facts.thermal >= 3 {
            threads = threads.min(2);
        }
        prefill_threads = threads;
        batch = batch.min(if facts.thermal >= 3 { MIN_BATCH } else { 128 });
        micro_batch = micro_batch.min(64).min(batch);
    }

    let gpu_layers = if !facts.vulkan || requested.gpu_layers <= 0 {
        if !facts.vulkan && requested.gpu_layers > 0 {
            notes.set(PlanNotes::GPU_DISABLED_NO_VULKAN);
        }
        0
    } else if facts.thermal >= 3 {
        // Critical thermal pressure sheds GPU offload immediately.
        0
    } else if would_exhaust_memory(facts, model_mib) {
        notes.set(PlanNotes::GPU_REDUCED_FOR_RAM);
        0
    } else {
        requested.gpu_layers
    };

    // mmap keeps a large weight file out of anonymous memory; it is only
    // disabled when the loader would otherwise fault the whole file in.
    let use_mmap = !(low_total_ram && model_mib > facts.total_ram_mib.saturating_mul(2));
    if !use_mmap {
        notes.set(PlanNotes::MMAP_DISABLED_LOW_RAM);
    }

    InferencePlan {
        threads,
        prefill_threads,
        batch,
        micro_batch,
        gpu_layers,
        // Flash attention is a kernel-side choice; the policy only refuses it
        // when the user turned it off or the device is severely throttled.
        flash_attention: requested.flash_attention && !facts.throttled(),
        use_mmap,
        kv_q8: requested.kv_q8 || memory_pressured,
        notes,
    }
}

/// The request unchanged, for a device whose facts could not be measured.
fn passthrough(requested: Requested) -> InferencePlan {
    let threads = if requested.threads == 0 {
        4
    } else {
        requested.threads
    };
    let batch = if requested.batch == 0 {
        512
    } else {
        requested.batch
    };
    InferencePlan {
        threads,
        prefill_threads: threads,
        batch,
        micro_batch: batch.min(MAX_MICRO_BATCH),
        gpu_layers: requested.gpu_layers,
        flash_attention: requested.flash_attention,
        use_mmap: true,
        kv_q8: requested.kv_q8,
        notes: PlanNotes::default(),
    }
}

/// True when a fully offloaded model plus the driver would not fit comfortably.
fn would_exhaust_memory(facts: DeviceFacts, model_mib: u64) -> bool {
    let available = if facts.available_ram_mib > 0 {
        facts.available_ram_mib
    } else {
        facts.total_ram_mib
    };
    if available == 0 {
        return false; // unknown: do not disable the backend the user asked for
    }
    // Weights grow ~15% once repacked, plus ~320 MiB of driver/staging buffers.
    let needed = model_mib.saturating_mul(115) / 100 + 320;
    needed > available.saturating_mul(3) / 4
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pixel() -> DeviceFacts {
        DeviceFacts {
            big_cores: 4,
            little_cores: 4,
            total_ram_mib: 12_288,
            available_ram_mib: 6_000,
            vulkan: true,
            thermal: 0,
        }
    }

    #[test]
    fn unmeasured_device_is_left_untouched() {
        let plan = plan(
            DeviceFacts::default(),
            Requested {
                threads: 4,
                batch: 512,
                gpu_layers: 99,
                ..Requested::default()
            },
            4_000,
        );
        assert_eq!(plan.threads, 4);
        assert_eq!(plan.gpu_layers, 99, "no measured facts means no override");
        assert_eq!(plan.notes.0, 0);
    }

    #[test]
    fn no_vulkan_device_gets_no_gpu_layers() {
        let facts = DeviceFacts {
            big_cores: 4,
            little_cores: 4,
            total_ram_mib: 8_192,
            available_ram_mib: 5_000,
            vulkan: false,
            thermal: 0,
        };
        let plan = plan(
            facts,
            Requested {
                gpu_layers: 99,
                ..Requested::default()
            },
            1_000,
        );
        assert_eq!(plan.gpu_layers, 0);
        assert!(plan.notes.has(PlanNotes::GPU_DISABLED_NO_VULKAN));
    }

    #[test]
    fn threads_are_clamped_to_cores_minus_one() {
        let facts = DeviceFacts {
            big_cores: 2,
            little_cores: 2,
            total_ram_mib: 8_192,
            vulkan: false,
            ..DeviceFacts::default()
        };
        let plan = plan(
            facts,
            Requested {
                threads: 8,
                ..Requested::default()
            },
            3_000,
        );
        assert_eq!(plan.threads, 3, "4 cores reserve one for the UI thread");
        assert!(plan.notes.has(PlanNotes::THREADS_CLAMPED));
    }

    #[test]
    fn low_ram_halves_the_batch_and_forces_q8_kv() {
        let facts = DeviceFacts {
            total_ram_mib: 2_048,
            available_ram_mib: 900,
            big_cores: 4,
            little_cores: 4,
            vulkan: false,
            thermal: 0,
        };
        let plan = plan(
            facts,
            Requested {
                batch: 512,
                ..Requested::default()
            },
            1_500,
        );
        assert_eq!(plan.batch, 256);
        assert!(plan.kv_q8);
        assert!(plan.notes.has(PlanNotes::LOW_RAM_BACKOFF));
    }

    #[test]
    fn thermal_backoff_reduces_workers_and_batch() {
        let mut facts = pixel();
        facts.thermal = 2;
        let plan = plan(
            facts,
            Requested {
                threads: 8,
                batch: 512,
                flash_attention: true,
                ..Requested::default()
            },
            4_000,
        );
        assert!(plan.threads <= 4);
        assert!(plan.batch <= 128);
        assert!(!plan.flash_attention);
        assert!(plan.notes.has(PlanNotes::THERMAL_BACKOFF));
    }

    #[test]
    fn gpu_is_disabled_when_offload_would_exhaust_memory() {
        let facts = DeviceFacts {
            total_ram_mib: 6_000,
            available_ram_mib: 2_000,
            big_cores: 4,
            little_cores: 4,
            vulkan: true,
            thermal: 0,
        };
        let plan = plan(
            facts,
            Requested {
                gpu_layers: 99,
                ..Requested::default()
            },
            4_500,
        );
        assert_eq!(plan.gpu_layers, 0);
        assert!(plan.notes.has(PlanNotes::GPU_REDUCED_FOR_RAM));
    }

    #[test]
    fn gpu_layers_survive_on_a_healthy_device() {
        let plan = plan(
            pixel(),
            Requested {
                gpu_layers: 99,
                threads: 6,
                batch: 512,
                ..Requested::default()
            },
            1_200,
        );
        assert_eq!(plan.gpu_layers, 99);
        assert_eq!(plan.threads, 6);
    }

    #[test]
    fn micro_batch_never_exceeds_its_cap() {
        let plan = plan(
            pixel(),
            Requested {
                batch: 1024,
                gpu_layers: 99,
                ..Requested::default()
            },
            1_000,
        );
        assert_eq!(plan.batch, 1024);
        assert!(plan.micro_batch <= MAX_MICRO_BATCH);
    }

    #[test]
    fn hetero_auto_uses_big_cores_for_decode_and_usable_cores_for_prefill() {
        let plan = plan(pixel(), Requested::default(), 1_200);
        assert_eq!(plan.threads, 4);
        assert_eq!(plan.prefill_threads, 7);
    }

    #[test]
    fn matches_shared_t41_policy_vectors() {
        let csv = include_str!("../tests/fixtures/t41_policy_vectors.csv");
        let mut checked = 0usize;
        for line in csv.lines() {
            let trimmed = line.trim();
            if trimmed.is_empty() || trimmed.starts_with('#') {
                continue;
            }
            let cols: Vec<&str> = trimmed.split(',').collect();
            assert_eq!(cols.len(), 22, "malformed fixture row: {trimmed}");
            let name = cols[0];
            let facts = DeviceFacts {
                big_cores: cols[1].parse().unwrap(),
                little_cores: cols[2].parse().unwrap(),
                total_ram_mib: cols[3].parse().unwrap(),
                available_ram_mib: cols[4].parse().unwrap(),
                vulkan: cols[5] == "1",
                thermal: cols[6].parse().unwrap(),
            };
            let req = Requested {
                threads: cols[7].parse().unwrap(),
                batch: cols[8].parse().unwrap(),
                gpu_layers: cols[9].parse().unwrap(),
                flash_attention: cols[10] == "1",
                kv_q8: cols[11] == "1",
            };
            let model_mib: u64 = cols[12].parse().unwrap();
            let got = plan(facts, req, model_mib);
            assert_eq!(
                got.threads,
                cols[13].parse::<u32>().unwrap(),
                "{name} threads"
            );
            assert_eq!(
                got.prefill_threads,
                cols[14].parse::<u32>().unwrap(),
                "{name} prefill_threads"
            );
            assert_eq!(got.batch, cols[15].parse::<u32>().unwrap(), "{name} batch");
            assert_eq!(
                got.micro_batch,
                cols[16].parse::<u32>().unwrap(),
                "{name} micro_batch"
            );
            assert_eq!(
                got.gpu_layers,
                cols[17].parse::<i32>().unwrap(),
                "{name} gpu_layers"
            );
            assert_eq!(
                got.flash_attention,
                cols[18] == "1",
                "{name} flash_attention"
            );
            assert_eq!(got.use_mmap, cols[19] == "1", "{name} use_mmap");
            assert_eq!(got.kv_q8, cols[20] == "1", "{name} kv_q8");
            assert_eq!(
                got.notes.0,
                cols[21].parse::<u32>().unwrap(),
                "{name} notes"
            );
            checked += 1;
        }
        assert!(checked >= 15);
    }
}
