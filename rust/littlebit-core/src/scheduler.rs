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

/// Why a lease request was refused.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Denial {
    /// Another engine, or the same engine under another lease, owns the process.
    Busy,
    /// The engine still has native work open, so it cannot be released.
    InUse,
}

/// The one ownership state machine in the process.
///
/// This is the authority: Kotlin holds no parallel copy of these rules, it only
/// forwards calls and reads the state back for display. The engine is an opaque
/// ordinal chosen by the caller; the lease token is opaque bytes compared for
/// equality only.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Ownership {
    holder: Option<(u32, Vec<u8>)>,
    uses: u32,
    last_denied: Option<u32>,
}

/// Result of an ownership operation, in a shape that crosses the C ABI.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct OwnershipState {
    pub has_holder: bool,
    pub holder_engine: u32,
    pub uses: u32,
    /// `u32::MAX` when nothing has been denied yet.
    pub last_denied: u32,
}

impl Ownership {
    pub fn new() -> Self {
        Self::default()
    }

    fn matches(&self, engine: u32, token: &[u8]) -> bool {
        matches!(&self.holder, Some((e, t)) if *e == engine && t.as_slice() == token)
    }

    /// Takes the engine, or confirms the caller already owns it.
    pub fn acquire(&mut self, engine: u32, token: &[u8]) -> Result<(), Denial> {
        match &self.holder {
            Some(_) => {
                if self.matches(engine, token) {
                    Ok(())
                } else {
                    self.last_denied = Some(engine);
                    Err(Denial::Busy)
                }
            }
            None => {
                self.holder = Some((engine, token.to_vec()));
                self.uses = 0;
                Ok(())
            }
        }
    }

    /// Drops the lease. Refused while native work is open: a cancelled run is
    /// not permission to free memory another thread is still reading.
    pub fn release(&mut self, engine: u32, token: &[u8]) -> bool {
        if !self.matches(engine, token) {
            return false;
        }
        if self.uses > 0 {
            return false;
        }
        self.holder = None;
        true
    }

    pub fn begin_use(&mut self, engine: u32, token: &[u8]) -> bool {
        if !self.matches(engine, token) {
            return false;
        }
        self.uses = self.uses.saturating_add(1);
        true
    }

    pub fn end_use(&mut self, engine: u32, token: &[u8]) -> bool {
        if !self.matches(engine, token) {
            return false;
        }
        if self.uses > 0 {
            self.uses -= 1;
        }
        true
    }

    pub fn owns(&self, engine: u32, token: &[u8]) -> bool {
        self.matches(engine, token)
    }

    /// True when `engine` may not start under `token` right now.
    pub fn is_busy_for(&self, engine: u32, token: &[u8]) -> bool {
        self.holder.is_some() && !self.matches(engine, token)
    }

    pub fn state(&self) -> OwnershipState {
        OwnershipState {
            has_holder: self.holder.is_some(),
            holder_engine: self.holder.as_ref().map(|(e, _)| *e).unwrap_or(0),
            uses: self.uses,
            last_denied: self.last_denied.unwrap_or(u32::MAX),
        }
    }

    /// The current lease token, or an empty slice when the engine is free.
    pub fn token(&self) -> &[u8] {
        self.holder
            .as_ref()
            .map(|(_, t)| t.as_slice())
            .unwrap_or(&[])
    }

    pub fn reset(&mut self) {
        *self = Self::default();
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
    fn ownership_is_unique_and_reentrant_for_the_same_lease() {
        let mut o = Ownership::new();
        assert_eq!(o.acquire(0, b"a"), Ok(()));
        assert_eq!(o.acquire(0, b"a"), Ok(()), "the same lease is re-entrant");
        assert_eq!(o.acquire(0, b"b"), Err(Denial::Busy));
        assert_eq!(o.acquire(1, b"a"), Err(Denial::Busy));
        assert_eq!(o.state().last_denied, 1);
        assert!(o.is_busy_for(1, b"a"));
        assert!(!o.is_busy_for(0, b"a"));
    }

    #[test]
    fn a_lease_cannot_be_released_while_native_work_is_open() {
        let mut o = Ownership::new();
        assert_eq!(o.acquire(0, b"a"), Ok(()));
        assert!(o.begin_use(0, b"a"));
        assert!(!o.release(0, b"a"), "open use must block the release");
        assert_eq!(o.state().uses, 1);
        assert!(o.end_use(0, b"a"));
        assert!(o.release(0, b"a"));
        assert!(!o.state().has_holder);
    }

    #[test]
    fn a_foreign_lease_cannot_use_or_release_the_engine() {
        let mut o = Ownership::new();
        assert_eq!(o.acquire(0, b"a"), Ok(()));
        assert!(!o.begin_use(0, b"b"));
        assert!(!o.end_use(0, b"b"));
        assert!(!o.release(0, b"b"));
        assert!(o.owns(0, b"a"));
        assert_eq!(o.token(), b"a");
    }

    #[test]
    fn another_engine_can_take_over_once_the_lease_is_released() {
        let mut o = Ownership::new();
        assert_eq!(o.acquire(0, b"a"), Ok(()));
        assert!(o.release(0, b"a"));
        assert_eq!(o.acquire(2, b"b"), Ok(()));
        assert_eq!(o.state().holder_engine, 2);
        o.reset();
        let state = o.state();
        assert!(!state.has_holder);
        assert_eq!(state.uses, 0);
        assert_eq!(
            state.last_denied,
            u32::MAX,
            "a reset forgets the last denial"
        );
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
