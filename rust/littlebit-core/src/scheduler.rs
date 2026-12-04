//! Operation arbitration (workstream T45).
//!
//! Android gives no useful arbitration between model loading, prefill, decode,
//! vision, image generation and speech: they all allocate and some share the
//! GPU. This is the deterministic state machine that `EngineCoordinator` uses as
//! its reference, with two properties that matter:
//!
//!  * every operation carries a *generation* id, so a late completion from a
//!    cancelled run cannot end the run that replaced it;
//!  * a phase transition is refused while another generation is mid-native-call
//!    instead of freeing memory underneath it.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Phase {
    Idle,
    Loading,
    Prefill,
    Decode,
    Unloading,
}

impl Phase {
    pub fn as_str(self) -> &'static str {
        match self {
            Phase::Idle => "idle",
            Phase::Loading => "loading",
            Phase::Prefill => "prefill",
            Phase::Decode => "decode",
            Phase::Unloading => "unloading",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Decision {
    /// The caller now owns the engine at this generation.
    Granted,
    /// Another generation owns the engine.
    Busy,
    /// The generation has been superseded; the caller must not touch native state.
    Stale,
    /// The per-generation open-operation budget is exhausted.
    TooMany,
}

#[derive(Debug)]
pub struct Arbiter {
    phase: Phase,
    generation: u64,
    open: u32,
    max_open: u32,
    stop: Option<u64>,
}

impl Arbiter {
    pub fn new(max_open: u32) -> Self {
        Self {
            phase: Phase::Idle,
            generation: 0,
            open: 0,
            max_open: max_open.max(1),
            stop: None,
        }
    }

    pub fn phase(&self) -> Phase {
        self.phase
    }

    pub fn generation(&self) -> u64 {
        self.generation
    }

    pub fn open_operations(&self) -> u32 {
        self.open
    }

    /// True when `generation` is still the current owner.
    pub fn is_current(&self, generation: u64) -> bool {
        generation == self.generation
    }

    /// Start a new generation unless native work is open for the current one.
    pub fn begin(&mut self, generation: u64, phase: Phase) -> Decision {
        if generation < self.generation {
            return Decision::Stale;
        }
        if generation > self.generation {
            if self.open > 0 {
                return Decision::Busy;
            }
            self.generation = generation;
            self.stop = None;
        } else if self.open >= self.max_open {
            return Decision::TooMany;
        }
        self.phase = phase;
        self.open = self.open.saturating_add(1);
        Decision::Granted
    }

    /// Release one open operation for `generation`. A stale generation changes
    /// nothing, which is exactly how a cancelled run's late callback behaves.
    pub fn end(&mut self, generation: u64) -> bool {
        if !self.is_current(generation) {
            return false;
        }
        if self.open > 0 {
            self.open -= 1;
        }
        if self.open == 0 {
            self.phase = Phase::Idle;
        }
        true
    }

    /// Ask the current generation to stop at its next safe boundary.
    pub fn request_stop(&mut self, generation: u64) -> bool {
        if !self.is_current(generation) {
            return false;
        }
        self.stop = Some(generation);
        true
    }

    pub fn stop_requested(&self, generation: u64) -> bool {
        self.stop == Some(generation)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn begins_and_ends_a_generation() {
        let mut a = Arbiter::new(2);
        assert_eq!(a.begin(1, Phase::Loading), Decision::Granted);
        assert_eq!(a.phase(), Phase::Loading);
        assert!(a.end(1));
        assert_eq!(a.phase(), Phase::Idle);
    }

    #[test]
    fn a_new_generation_cannot_start_while_native_work_is_open() {
        let mut a = Arbiter::new(2);
        assert_eq!(a.begin(1, Phase::Decode), Decision::Granted);
        assert_eq!(a.begin(2, Phase::Loading), Decision::Busy);
        assert!(a.end(1));
        assert_eq!(a.begin(2, Phase::Loading), Decision::Granted);
    }

    #[test]
    fn a_late_callback_from_a_stale_generation_is_ignored() {
        let mut a = Arbiter::new(2);
        assert_eq!(a.begin(1, Phase::Decode), Decision::Granted);
        assert!(a.end(1));
        assert_eq!(a.begin(2, Phase::Decode), Decision::Granted);
        assert!(!a.end(1), "generation 1 must not release generation 2");
        assert_eq!(a.open_operations(), 1);
    }

    #[test]
    fn open_operations_are_bounded() {
        let mut a = Arbiter::new(1);
        assert_eq!(a.begin(1, Phase::Prefill), Decision::Granted);
        assert_eq!(a.begin(1, Phase::Prefill), Decision::TooMany);
    }

    #[test]
    fn stop_is_scoped_to_the_generation() {
        let mut a = Arbiter::new(1);
        assert_eq!(a.begin(7, Phase::Decode), Decision::Granted);
        assert!(a.request_stop(7));
        assert!(a.stop_requested(7));
        assert!(!a.request_stop(6));
        assert!(!a.stop_requested(6));
    }
}
