//! GGUF header validation (workstream T44).
//!
//! This is deliberately *not* an inference engine and not a full GGUF parser.
//! It answers one question before an expensive allocation: "is this file a
//! structurally sane GGUF v2/v3 header?" The pinned llama.cpp loader remains
//! the authority on whether a model is loadable; this only rejects files that
//! cannot be, with a specific reason.
//!
//! Every read is bounds-checked, counts are capped, and no allocation is sized
//! from an untrusted field.

use std::fmt;

/// GGUF magic (`GGUF` little-endian).
pub const MAGIC: u32 = 0x4655_4747;
pub const MAX_TENSORS: u64 = 1_000_000;
pub const MAX_METADATA: u64 = 200_000;
pub const MAX_STRING: u64 = 1 << 20;
/// Metadata keys are short; a longer one is a corrupt file, not a valid entry.
pub const MAX_KEY: u64 = 1 << 16;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum GgufError {
    Truncated,
    BadMagic,
    UnsupportedVersion(u32),
    TooManyTensors(u64),
    TooManyMetadata(u64),
    BadString(u64),
    UnsupportedValueType(u32),
    /// An array element or metadata payload runs past the inspected window.
    MetadataOverrun,
}

impl fmt::Display for GgufError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            GgufError::Truncated => write!(f, "the file ends before the GGUF header does"),
            GgufError::BadMagic => write!(f, "not a GGUF file (bad magic)"),
            GgufError::UnsupportedVersion(v) => write!(f, "unsupported GGUF version {v}"),
            GgufError::TooManyTensors(n) => write!(f, "implausible tensor count {n}"),
            GgufError::TooManyMetadata(n) => write!(f, "implausible metadata count {n}"),
            GgufError::BadString(n) => write!(f, "implausible string length {n}"),
            GgufError::UnsupportedValueType(t) => write!(f, "unknown metadata value type {t}"),
            GgufError::MetadataOverrun => write!(f, "GGUF metadata runs past the inspected window"),
        }
    }
}

impl std::error::Error for GgufError {}

/// What the header states about the model.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct GgufInfo {
    pub version: u32,
    pub tensor_count: u64,
    pub kv_count: u64,
    pub architecture: Option<String>,
    pub file_type: Option<u32>,
}

struct Cursor<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> Cursor<'a> {
    fn new(bytes: &'a [u8]) -> Self {
        Self { bytes, pos: 0 }
    }

    fn need(&self, n: usize) -> Result<(), GgufError> {
        if self
            .pos
            .checked_add(n)
            .is_some_and(|end| end <= self.bytes.len())
        {
            Ok(())
        } else {
            Err(GgufError::Truncated)
        }
    }

    fn u32(&mut self) -> Result<u32, GgufError> {
        self.need(4)?;
        let mut raw = [0u8; 4];
        raw.copy_from_slice(&self.bytes[self.pos..self.pos + 4]);
        self.pos += 4;
        Ok(u32::from_le_bytes(raw))
    }

    fn u64(&mut self) -> Result<u64, GgufError> {
        self.need(8)?;
        let mut raw = [0u8; 8];
        raw.copy_from_slice(&self.bytes[self.pos..self.pos + 8]);
        self.pos += 8;
        Ok(u64::from_le_bytes(raw))
    }

    fn skip(&mut self, n: u64) -> Result<(), GgufError> {
        let n = usize::try_from(n).map_err(|_| GgufError::MetadataOverrun)?;
        self.need(n)?;
        self.pos += n;
        Ok(())
    }

    fn string(&mut self, cap: u64) -> Result<String, GgufError> {
        let len = self.u64()?;
        if len > cap {
            return Err(GgufError::BadString(len));
        }
        let len = len as usize;
        self.need(len)?;
        let slice = &self.bytes[self.pos..self.pos + len];
        self.pos += len;
        Ok(String::from_utf8_lossy(slice).into_owned())
    }
}

/// Fixed byte width of a GGUF scalar value type, or `None` for arrays and for
/// types this checker does not know.
fn scalar_width(value_type: u32) -> Option<u64> {
    match value_type {
        0 | 1 | 7 => Some(1), // u8, i8, bool
        2 | 3 => Some(2),     // u16, i16
        4..=6 => Some(4),     // u32, i32, f32
        10..=12 => Some(8),   // u64, i64, f64
        _ => None,
    }
}

/// Validate a header. `bytes` may be only the first window of the file.
pub fn validate(bytes: &[u8]) -> Result<GgufInfo, GgufError> {
    let mut c = Cursor::new(bytes);
    let magic = c.u32()?;
    if magic != MAGIC {
        return Err(GgufError::BadMagic);
    }
    let version = c.u32()?;
    if !(2..=3).contains(&version) {
        return Err(GgufError::UnsupportedVersion(version));
    }
    let tensor_count = c.u64()?;
    if tensor_count > MAX_TENSORS {
        return Err(GgufError::TooManyTensors(tensor_count));
    }
    let kv_count = c.u64()?;
    if kv_count > MAX_METADATA {
        return Err(GgufError::TooManyMetadata(kv_count));
    }

    let mut architecture = None;
    let mut file_type = None;
    for _ in 0..kv_count {
        let key = c.string(MAX_KEY)?;
        let value_type = c.u32()?;
        match value_type {
            8 => {
                let value = c.string(MAX_STRING)?;
                if key == "general.architecture" {
                    architecture = Some(value);
                }
            }
            9 => {
                let element = c.u32()?;
                let count = c.u64()?;
                if count > MAX_TENSORS {
                    return Err(GgufError::MetadataOverrun);
                }
                if element == 8 {
                    for _ in 0..count {
                        c.string(MAX_STRING)?;
                    }
                } else {
                    let width =
                        scalar_width(element).ok_or(GgufError::UnsupportedValueType(element))?;
                    c.skip(width.saturating_mul(count))?;
                }
            }
            other => {
                let width = scalar_width(other).ok_or(GgufError::UnsupportedValueType(other))?;
                if width == 4 && key == "general.file_type" {
                    // Re-read as u32 without moving the cursor twice.
                    let start = c.pos;
                    let value = c.u32()?;
                    file_type = Some(value);
                    debug_assert_eq!(c.pos, start + 4);
                } else {
                    c.skip(width)?;
                }
            }
        }
    }

    Ok(GgufInfo {
        version,
        tensor_count,
        kv_count,
        architecture,
        file_type,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn header(version: u32, tensors: u64, kvs: u64) -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(&MAGIC.to_le_bytes());
        out.extend_from_slice(&version.to_le_bytes());
        out.extend_from_slice(&tensors.to_le_bytes());
        out.extend_from_slice(&kvs.to_le_bytes());
        out
    }

    fn gguf_string(out: &mut Vec<u8>, value: &str) {
        out.extend_from_slice(&(value.len() as u64).to_le_bytes());
        out.extend_from_slice(value.as_bytes());
    }

    #[test]
    fn accepts_a_minimal_v3_header() {
        let info = validate(&header(3, 0, 0)).expect("valid");
        assert_eq!(info.version, 3);
        assert_eq!(info.tensor_count, 0);
    }

    #[test]
    fn rejects_bad_magic() {
        let mut bytes = header(3, 0, 0);
        bytes[0] = b'X';
        assert_eq!(validate(&bytes), Err(GgufError::BadMagic));
    }

    #[test]
    fn rejects_unsupported_versions() {
        assert_eq!(
            validate(&header(1, 0, 0)),
            Err(GgufError::UnsupportedVersion(1))
        );
        assert_eq!(
            validate(&header(4, 0, 0)),
            Err(GgufError::UnsupportedVersion(4))
        );
    }

    #[test]
    fn rejects_implausible_counts() {
        assert_eq!(
            validate(&header(3, MAX_TENSORS + 1, 0)),
            Err(GgufError::TooManyTensors(MAX_TENSORS + 1))
        );
        assert_eq!(
            validate(&header(3, 0, MAX_METADATA + 1)),
            Err(GgufError::TooManyMetadata(MAX_METADATA + 1))
        );
    }

    #[test]
    fn rejects_truncated_metadata() {
        let mut bytes = header(3, 0, 1);
        gguf_string(&mut bytes, "general.architecture");
        // value type missing entirely
        assert_eq!(validate(&bytes), Err(GgufError::Truncated));
    }

    #[test]
    fn reads_architecture_and_file_type() {
        let mut bytes = header(3, 0, 2);
        gguf_string(&mut bytes, "general.architecture");
        bytes.extend_from_slice(&8u32.to_le_bytes());
        gguf_string(&mut bytes, "qwen3");
        gguf_string(&mut bytes, "general.file_type");
        bytes.extend_from_slice(&4u32.to_le_bytes());
        bytes.extend_from_slice(&15u32.to_le_bytes());

        let info = validate(&bytes).expect("valid");
        assert_eq!(info.architecture.as_deref(), Some("qwen3"));
        assert_eq!(info.file_type, Some(15));
    }

    #[test]
    fn rejects_unknown_value_types_without_allocating() {
        let mut bytes = header(3, 0, 1);
        gguf_string(&mut bytes, "x");
        bytes.extend_from_slice(&99u32.to_le_bytes());
        assert_eq!(validate(&bytes), Err(GgufError::UnsupportedValueType(99)));
    }

    #[test]
    fn truncated_fixed_header_is_reported_not_panicked() {
        assert_eq!(validate(&[0x47, 0x47]), Err(GgufError::Truncated));
        assert_eq!(validate(&[]), Err(GgufError::Truncated));
    }
}
