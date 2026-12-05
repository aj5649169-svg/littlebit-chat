//! GGUF structural validation and compatibility (workstream T44).
//!
//! This is deliberately *not* an inference engine and not a full GGUF parser.
//! It answers one question before an expensive allocation: "is this file a
//! structurally sane GGUF v2/v3 file, and can this build attempt to load it?"
//! The pinned llama.cpp loader remains the authority on whether a model is
//! loadable; this only rejects files that cannot be, with a specific reason.
//!
//! Every read is bounds-checked, counts are capped, and no allocation is sized
//! from an untrusted field. A caller may pass only a prefix of the file together
//! with the real file length: running out of that window is [`GgufError::Incomplete`]
//! (inconclusive), while running out of the real file is [`GgufError::Truncated`]
//! (a broken download). The two are never conflated.

use std::collections::HashSet;
use std::fmt;

/// GGUF magic (`GGUF` little-endian).
pub const MAGIC: u32 = 0x4655_4747;
pub const MAX_TENSORS: u64 = 1_000_000;
pub const MAX_METADATA: u64 = 200_000;
pub const MAX_STRING: u64 = 1 << 20;
/// Metadata keys are short; a longer one is a corrupt file, not a valid entry.
pub const MAX_KEY: u64 = 1 << 16;
/// Tensor names are shorter still.
pub const MAX_TENSOR_NAME: u64 = 1 << 12;
/// An array element count is metadata, not a tensor dimension.
pub const MAX_ARRAY_ELEMENTS: u64 = 16_000_000;
/// GGML supports up to four dimensions; accept a little more without trusting it.
pub const MAX_DIMS: u32 = 8;
/// No single dimension of a real model approaches this.
pub const MAX_DIM: u64 = 1 << 40;
/// GGUF default alignment when `general.alignment` is absent.
pub const DEFAULT_ALIGNMENT: u64 = 32;
/// Highest `general.file_type` this build knows (0..=42, including LittleBit Q1_0).
pub const MAX_FILE_TYPE: u32 = 42;
/// A tensor type above this is not a GGML type this build can reason about.
pub const MAX_TENSOR_TYPE: u32 = 63;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum GgufError {
    /// The real file ends before the header does.
    Truncated,
    /// The inspected window ends first; the real file continues.
    Incomplete,
    BadMagic,
    UnsupportedVersion(u32),
    TooManyTensors(u64),
    TooManyMetadata(u64),
    BadString(u64),
    UnsupportedValueType(u32),
    /// An array element or metadata payload runs past the inspected window.
    MetadataOverrun,
    /// The same metadata key appears twice.
    DuplicateKey,
    /// The same tensor name appears twice.
    DuplicateTensor,
    /// A tensor entry is structurally invalid (index in the payload).
    BadTensor(u64),
    /// A tensor type ordinal is beyond anything this build can reason about.
    UnsupportedTensorType(u32),
    /// A tensor's data would start or end outside the real file.
    TensorOutOfBounds,
    /// A tensor offset is not aligned to `general.alignment`.
    BadAlignment(u64),
    /// Checked arithmetic overflowed a `u64`.
    Overflow,
}

impl fmt::Display for GgufError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            GgufError::Truncated => write!(f, "the file ends before the GGUF header does"),
            GgufError::Incomplete => {
                write!(f, "the inspected window ends before the GGUF header does")
            }
            GgufError::BadMagic => write!(f, "not a GGUF file (bad magic)"),
            GgufError::UnsupportedVersion(v) => write!(f, "unsupported GGUF version {v}"),
            GgufError::TooManyTensors(n) => write!(f, "implausible tensor count {n}"),
            GgufError::TooManyMetadata(n) => write!(f, "implausible metadata count {n}"),
            GgufError::BadString(n) => write!(f, "implausible string length {n}"),
            GgufError::UnsupportedValueType(t) => write!(f, "unknown metadata value type {t}"),
            GgufError::MetadataOverrun => write!(f, "GGUF metadata runs past the inspected window"),
            GgufError::DuplicateKey => write!(f, "the GGUF metadata contains a duplicate key"),
            GgufError::DuplicateTensor => {
                write!(f, "the GGUF tensor table contains a duplicate name")
            }
            GgufError::BadTensor(i) => write!(f, "tensor entry {i} has invalid dimensions"),
            GgufError::UnsupportedTensorType(t) => {
                write!(f, "tensor type {t} is not known to this build")
            }
            GgufError::TensorOutOfBounds => write!(f, "a tensor's data lies outside the file"),
            GgufError::BadAlignment(o) => write!(f, "tensor offset {o} is not aligned"),
            GgufError::Overflow => write!(f, "GGUF sizes overflow 64-bit arithmetic"),
        }
    }
}

impl std::error::Error for GgufError {}

/// What the header states about the model.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct GgufInfo {
    pub version: u32,
    pub tensor_count: u64,
    pub kv_count: u64,
    pub architecture: Option<String>,
    pub file_type: Option<u32>,
    pub tokenizer_model: Option<String>,
    pub has_chat_template: bool,
    pub alignment: u64,
    pub block_count: u32,
    pub context_length: u32,
    pub head_count: u32,
    pub head_count_kv: u32,
    pub embedding_length: u32,
    pub key_length: u32,
    /// Distinct tensor types, bounded to [`MAX_TENSOR_TYPE`].
    pub tensor_types: Vec<u32>,
    /// Sum of the tensor payloads whose size could be computed.
    pub tensor_bytes: u64,
    /// True when no tensor payload bounds were skipped, including an empty table.
    pub tensor_bounds_checked: bool,
    /// A CLIP/mmproj projector, not a language model.
    pub is_projector: bool,
    /// A diffusion/image-generation GGUF, not a text model.
    pub is_diffusion: bool,
}

/// Metadata flags carried over the C ABI so Kotlin does not re-derive them.
pub const FLAG_HAS_ARCHITECTURE: u32 = 1 << 0;
pub const FLAG_HAS_FILE_TYPE: u32 = 1 << 1;
pub const FLAG_HAS_TOKENIZER: u32 = 1 << 2;
pub const FLAG_HAS_CHAT_TEMPLATE: u32 = 1 << 3;
pub const FLAG_IS_PROJECTOR: u32 = 1 << 4;
pub const FLAG_IS_DIFFUSION: u32 = 1 << 5;
/// No tensor payload bounds were skipped.
pub const FLAG_TENSOR_BOUNDS_CHECKED: u32 = 1 << 6;
pub const FLAG_INCOMPLETE: u32 = 1 << 7;

/// Compatibility warnings (non-blocking).
pub const COMPAT_WARN_UNKNOWN_ARCHITECTURE: u32 = 1 << 8;
pub const COMPAT_WARN_UNKNOWN_QUANTIZATION: u32 = 1 << 9;
pub const COMPAT_WARN_MISSING_TOKENIZER: u32 = 1 << 10;
pub const COMPAT_WARN_NO_CHAT_TEMPLATE: u32 = 1 << 11;
pub const COMPAT_WARN_TENSOR_BOUNDS_UNCHECKED: u32 = 1 << 12;

/// Compatibility errors (blocking for the requested role).
pub const COMPAT_ERR_PROJECTOR_AS_TEXT: u32 = 1 << 16;
pub const COMPAT_ERR_TEXT_AS_PROJECTOR: u32 = 1 << 17;
pub const COMPAT_ERR_DIFFUSION_AS_TEXT: u32 = 1 << 18;
pub const COMPAT_ERR_UNSUPPORTED_QUANTIZATION: u32 = 1 << 19;
pub const COMPAT_ERR_MISSING_ARCHITECTURE: u32 = 1 << 20;
pub const COMPAT_ERR_UNKNOWN_TENSOR_TYPE: u32 = 1 << 21;

pub const COMPAT_ERROR_MASK: u32 = COMPAT_ERR_PROJECTOR_AS_TEXT
    | COMPAT_ERR_TEXT_AS_PROJECTOR
    | COMPAT_ERR_DIFFUSION_AS_TEXT
    | COMPAT_ERR_UNSUPPORTED_QUANTIZATION
    | COMPAT_ERR_MISSING_ARCHITECTURE
    | COMPAT_ERR_UNKNOWN_TENSOR_TYPE;

struct Cursor<'a> {
    bytes: &'a [u8],
    pos: usize,
    file_size: u64,
}

impl<'a> Cursor<'a> {
    fn new(bytes: &'a [u8], file_size: u64) -> Self {
        // A caller that does not know the length treats the buffer as the file.
        // A caller that passes a shorter length than the buffer is wrong; the
        // bytes that were actually supplied are authoritative.
        let file_size = file_size.max(bytes.len() as u64);
        Self {
            bytes,
            pos: 0,
            file_size,
        }
    }

    /// The header stopped early. This is only "truncated" when the real file
    /// ends here; a prefix window that ended first is merely incomplete.
    fn fail(&self) -> GgufError {
        if self.file_size > self.bytes.len() as u64 {
            GgufError::Incomplete
        } else {
            GgufError::Truncated
        }
    }

    fn need(&self, n: usize) -> Result<(), GgufError> {
        if self
            .pos
            .checked_add(n)
            .is_some_and(|end| end <= self.bytes.len())
        {
            Ok(())
        } else {
            Err(self.fail())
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
        let n = usize::try_from(n).map_err(|_| self.fail())?;
        self.need(n)?;
        self.pos += n;
        Ok(())
    }

    fn string(&mut self, cap: u64) -> Result<String, GgufError> {
        let len = self.u64()?;
        if len > cap {
            return Err(GgufError::BadString(len));
        }
        let len = usize::try_from(len).map_err(|_| GgufError::BadString(len))?;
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

#[derive(Default)]
struct Meta {
    architecture: Option<String>,
    file_type: Option<u32>,
    tokenizer_model: Option<String>,
    has_chat_template: bool,
    alignment: u64,
    block_count: u32,
    context_length: u32,
    head_count: u32,
    head_count_kv: u32,
    embedding_length: u32,
    key_length: u32,
}

/// True when `key` belongs to the model architecture that was already read.
///
/// Keys normally arrive after `general.architecture`; a key before it is
/// accepted because the field order is not guaranteed.
fn belongs_to_architecture(key: &str, architecture: &Option<String>) -> bool {
    match architecture {
        Some(arch) if !arch.is_empty() => key
            .strip_prefix(arch.as_str())
            .is_some_and(|rest| rest.starts_with('.')),
        _ => true,
    }
}

fn capture_u32(key: &str, value: u32, meta: &mut Meta) {
    if key == "general.file_type" {
        meta.file_type = Some(value);
        return;
    }
    if key == "general.alignment" {
        meta.alignment = u64::from(value);
        return;
    }
    if !belongs_to_architecture(key, &meta.architecture) {
        return;
    }
    if key.ends_with(".block_count") {
        meta.block_count = value;
    } else if key.ends_with(".context_length") {
        meta.context_length = value;
    } else if key.ends_with(".attention.head_count_kv") {
        meta.head_count_kv = value;
    } else if key.ends_with(".attention.head_count") {
        meta.head_count = value;
    } else if key.ends_with(".embedding_length") {
        meta.embedding_length = value;
    } else if key.ends_with(".attention.key_length") {
        meta.key_length = value;
    }
}

/// Payload bytes of a tensor, for the GGML types whose block layout is stable.
///
/// Types newer than BF16 (TQ/MXFP4/NVFP4 and the LittleBit Q1_0 family) return
/// `None`: their enum ordinals depend on the pinned patched engine, so refusing
/// to guess is what keeps custom quantizations loadable. The caller then only
/// checks that the tensor starts inside the file.
fn tensor_nbytes(tensor_type: u32, elements: u64) -> Result<Option<u64>, GgufError> {
    let (block, bytes) = match tensor_type {
        0 => (1, 4),      // F32
        1 => (1, 2),      // F16
        2 => (32, 18),    // Q4_0
        3 => (32, 20),    // Q4_1
        6 => (32, 22),    // Q5_0
        7 => (32, 24),    // Q5_1
        8 => (32, 34),    // Q8_0
        9 => (32, 36),    // Q8_1
        10 => (256, 84),  // Q2_K
        11 => (256, 110), // Q3_K
        12 => (256, 144), // Q4_K
        13 => (256, 176), // Q5_K
        14 => (256, 210), // Q6_K
        15 => (256, 292), // Q8_K
        16 => (256, 66),  // IQ2_XXS
        17 => (256, 74),  // IQ2_XS
        18 => (256, 98),  // IQ3_XXS
        19 => (256, 50),  // IQ1_S
        20 => (32, 18),   // IQ4_NL
        21 => (256, 110), // IQ3_S
        22 => (256, 82),  // IQ2_S
        23 => (256, 136), // IQ4_XS
        24 => (1, 1),     // I8
        25 => (1, 2),     // I16
        26 => (1, 4),     // I32
        27 => (1, 8),     // I64
        28 => (1, 8),     // F64
        29 => (256, 56),  // IQ1_M
        30 => (1, 2),     // BF16
        _ => return Ok(None),
    };
    elements
        .div_ceil(block)
        .checked_mul(bytes)
        .map(Some)
        .ok_or(GgufError::Overflow)
}

fn align_up(value: u64, alignment: u64) -> Result<u64, GgufError> {
    if alignment == 0 || !alignment.is_power_of_two() {
        return Err(GgufError::BadAlignment(alignment));
    }
    let remainder = value % alignment;
    if remainder == 0 {
        Ok(value)
    } else {
        value
            .checked_add(alignment - remainder)
            .ok_or(GgufError::Overflow)
    }
}

fn is_diffusion_architecture(architecture: &str) -> bool {
    let lower = architecture.to_ascii_lowercase();
    [
        "flux",
        "sdxl",
        "stable-diffusion",
        "stable_diffusion",
        "sd3",
        "aura",
        "qwen_image",
        "qwen-image",
        "lumina",
        "hunyuan",
        "wan",
    ]
    .iter()
    .any(|needle| lower.contains(needle))
}

fn is_projector_tensor(name: &str) -> bool {
    name.starts_with("mmproj")
        || name.starts_with("v.blk")
        || name.starts_with("v.position_embd")
        || name.starts_with("v.patch_embd")
}

/// Validate a header when the buffer is the whole file.
pub fn validate(bytes: &[u8]) -> Result<GgufInfo, GgufError> {
    validate_window(bytes, bytes.len() as u64)
}

/// Validate a header. `bytes` may be only the first window of the file;
/// `file_size` is the real length, so an exhausted window is reported as
/// [`GgufError::Incomplete`] rather than as corruption.
pub fn validate_window(bytes: &[u8], file_size: u64) -> Result<GgufInfo, GgufError> {
    let mut c = Cursor::new(bytes, file_size);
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

    let mut meta = Meta::default();
    let mut seen_keys = HashSet::new();
    for _ in 0..kv_count {
        let key = c.string(MAX_KEY)?;
        if !seen_keys.insert(key.clone()) {
            return Err(GgufError::DuplicateKey);
        }
        let value_type = c.u32()?;
        match value_type {
            8 => {
                let value = c.string(MAX_STRING)?;
                match key.as_str() {
                    "general.architecture" => meta.architecture = Some(value),
                    "tokenizer.ggml.model" => meta.tokenizer_model = Some(value),
                    "tokenizer.chat_template" => meta.has_chat_template = true,
                    _ => {}
                }
            }
            9 => {
                let element = c.u32()?;
                let count = c.u64()?;
                if count > MAX_ARRAY_ELEMENTS {
                    return Err(GgufError::MetadataOverrun);
                }
                if element == 8 {
                    for _ in 0..count {
                        c.string(MAX_STRING)?;
                    }
                } else {
                    let width =
                        scalar_width(element).ok_or(GgufError::UnsupportedValueType(element))?;
                    let total = width.checked_mul(count).ok_or(GgufError::Overflow)?;
                    c.skip(total)?;
                }
            }
            other => {
                let width = scalar_width(other).ok_or(GgufError::UnsupportedValueType(other))?;
                match other {
                    4 => {
                        let value = c.u32()?;
                        capture_u32(&key, value, &mut meta);
                    }
                    5 => {
                        let value = c.u32()?;
                        if value <= u32::MAX / 2 {
                            capture_u32(&key, value, &mut meta);
                        }
                    }
                    _ => c.skip(width)?,
                }
            }
        }
    }

    if meta.alignment == 0 {
        meta.alignment = DEFAULT_ALIGNMENT;
    }
    align_up(0, meta.alignment)?;

    let mut seen_tensors = HashSet::new();
    let mut tensor_types = HashSet::new();
    let mut entries: Vec<(u64, Option<u64>)> =
        Vec::with_capacity(usize::try_from(tensor_count.min(MAX_TENSORS)).unwrap_or(0));
    let mut is_projector = false;
    let mut is_diffusion = false;
    let mut bounds_checked = true;

    for index in 0..tensor_count {
        let name = c.string(MAX_TENSOR_NAME)?;
        if is_projector_tensor(&name)
            || name.contains("double_blocks")
            || name.contains("single_blocks")
        {
            is_projector |= is_projector_tensor(&name);
            is_diffusion |= name.contains("double_blocks") || name.contains("single_blocks");
        }
        if !seen_tensors.insert(name) {
            return Err(GgufError::DuplicateTensor);
        }
        let dims = c.u32()?;
        if dims == 0 || dims > MAX_DIMS {
            return Err(GgufError::BadTensor(index));
        }
        let mut elements = 1u64;
        for _ in 0..dims {
            let dim = c.u64()?;
            if dim == 0 || dim > MAX_DIM {
                return Err(GgufError::BadTensor(index));
            }
            elements = elements.checked_mul(dim).ok_or(GgufError::Overflow)?;
        }
        let tensor_type = c.u32()?;
        if tensor_type > MAX_TENSOR_TYPE {
            return Err(GgufError::UnsupportedTensorType(tensor_type));
        }
        let offset = c.u64()?;
        if offset % meta.alignment != 0 {
            return Err(GgufError::BadAlignment(offset));
        }
        tensor_types.insert(tensor_type);
        let nbytes = tensor_nbytes(tensor_type, elements)?;
        if nbytes.is_none() {
            bounds_checked = false;
        }
        entries.push((offset, nbytes));
    }

    let data_start = align_up(c.pos as u64, meta.alignment)?;
    if tensor_count > 0 && data_start > c.file_size {
        return Err(c.fail());
    }
    let mut tensor_bytes = 0u64;
    for (offset, nbytes) in &entries {
        let start = data_start.checked_add(*offset).ok_or(GgufError::Overflow)?;
        if start > c.file_size {
            return Err(GgufError::TensorOutOfBounds);
        }
        if let Some(bytes) = nbytes {
            let end = start.checked_add(*bytes).ok_or(GgufError::Overflow)?;
            if end > c.file_size {
                return Err(GgufError::TensorOutOfBounds);
            }
            tensor_bytes = tensor_bytes
                .checked_add(*bytes)
                .ok_or(GgufError::Overflow)?;
        }
    }

    if meta
        .architecture
        .as_deref()
        .is_some_and(is_diffusion_architecture)
    {
        is_diffusion = true;
    }

    if meta.architecture.as_deref() == Some("clip") {
        is_projector = true;
    }

    let mut tensor_types: Vec<u32> = tensor_types.into_iter().collect();
    tensor_types.sort_unstable();

    Ok(GgufInfo {
        version,
        tensor_count,
        kv_count,
        architecture: meta.architecture,
        file_type: meta.file_type,
        tokenizer_model: meta.tokenizer_model,
        has_chat_template: meta.has_chat_template,
        alignment: meta.alignment,
        block_count: meta.block_count,
        context_length: meta.context_length,
        head_count: meta.head_count,
        head_count_kv: meta.head_count_kv,
        embedding_length: meta.embedding_length,
        key_length: meta.key_length,
        tensor_types,
        tensor_bytes,
        tensor_bounds_checked: bounds_checked,
        is_projector,
        is_diffusion,
    })
}

/// File types this build knows: ordinary GGUF quants plus the LittleBit
/// Q1_0/0.55-bit family. The ordinals mirror `GgufHeader.quants` in Kotlin;
/// 5, 6, 33, 34 and 35 are retired/absent slots, not valid file types. Type 4
/// (`Q4_1_SOME_F16`) is old but still a real ordinary GGUF.
pub fn file_type_supported(file_type: u32) -> bool {
    matches!(file_type, 0..=4 | 7..=32 | 36..=42)
}

/// Metadata flags for the C ABI.
pub fn flags(info: &GgufInfo) -> u32 {
    let mut flags = 0;
    if info.architecture.is_some() {
        flags |= FLAG_HAS_ARCHITECTURE;
    }
    if info.file_type.is_some() {
        flags |= FLAG_HAS_FILE_TYPE;
    }
    if info.tokenizer_model.is_some() {
        flags |= FLAG_HAS_TOKENIZER;
    }
    if info.has_chat_template {
        flags |= FLAG_HAS_CHAT_TEMPLATE;
    }
    if info.is_projector {
        flags |= FLAG_IS_PROJECTOR;
    }
    if info.is_diffusion {
        flags |= FLAG_IS_DIFFUSION;
    }
    if info.tensor_bounds_checked {
        flags |= FLAG_TENSOR_BOUNDS_CHECKED;
    }
    flags
}

/// Compatibility for the requested role.
///
/// `projector` is true when the caller wants a vision `mmproj`; false for a text
/// language model. Warnings never block; `COMPAT_ERROR_MASK` bits do.
pub fn compatibility(info: &GgufInfo, projector: bool) -> u32 {
    let mut result = 0;
    if projector {
        if !info.is_projector {
            result |= COMPAT_ERR_TEXT_AS_PROJECTOR;
        }
    } else {
        if info.is_projector {
            result |= COMPAT_ERR_PROJECTOR_AS_TEXT;
        }
        if info.is_diffusion {
            result |= COMPAT_ERR_DIFFUSION_AS_TEXT;
        }
        if info.architecture.is_none() && info.tensor_count > 0 {
            result |= COMPAT_ERR_MISSING_ARCHITECTURE;
        }
    }
    if let Some(file_type) = info.file_type {
        if !file_type_supported(file_type) {
            result |= COMPAT_ERR_UNSUPPORTED_QUANTIZATION;
        }
    }
    if !info.tensor_bounds_checked {
        result |= COMPAT_WARN_TENSOR_BOUNDS_UNCHECKED;
    }
    // A projector may legitimately omit an architecture; the tensor names still
    // identify it. A text model without one is a blocking error above.
    if !projector && info.architecture.as_deref() == Some("unknown") {
        result |= COMPAT_WARN_UNKNOWN_ARCHITECTURE;
    }
    if !projector {
        if info.tokenizer_model.is_none() {
            result |= COMPAT_WARN_MISSING_TOKENIZER;
        }
        if !info.has_chat_template {
            result |= COMPAT_WARN_NO_CHAT_TEMPLATE;
        }
    }
    result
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

    fn metadata_string(out: &mut Vec<u8>, key: &str, value: &str) {
        gguf_string(out, key);
        out.extend_from_slice(&8u32.to_le_bytes());
        gguf_string(out, value);
    }

    fn metadata_u32(out: &mut Vec<u8>, key: &str, value: u32) {
        gguf_string(out, key);
        out.extend_from_slice(&4u32.to_le_bytes());
        out.extend_from_slice(&value.to_le_bytes());
    }

    fn tensor(out: &mut Vec<u8>, name: &str, dims: &[u64], tensor_type: u32, offset: u64) {
        gguf_string(out, name);
        out.extend_from_slice(&(dims.len() as u32).to_le_bytes());
        for dim in dims {
            out.extend_from_slice(&dim.to_le_bytes());
        }
        out.extend_from_slice(&tensor_type.to_le_bytes());
        out.extend_from_slice(&offset.to_le_bytes());
    }

    /// A complete, small, valid text GGUF with one F32 tensor.
    fn valid_model() -> Vec<u8> {
        let mut bytes = header(3, 1, 5);
        metadata_string(&mut bytes, "general.architecture", "qwen3");
        metadata_u32(&mut bytes, "general.file_type", 15);
        metadata_string(&mut bytes, "tokenizer.ggml.model", "gpt2");
        metadata_string(&mut bytes, "tokenizer.chat_template", "{{ messages }}");
        metadata_u32(&mut bytes, "qwen3.block_count", 1);
        tensor(&mut bytes, "token_embd.weight", &[4], 0, 0);
        // Tensor data start is aligned to 32; add the payload.
        let start = align_up(bytes.len() as u64, DEFAULT_ALIGNMENT).expect("align");
        bytes.resize(start as usize, 0);
        bytes.resize(start as usize + 16, 0);
        bytes
    }

    #[test]
    fn accepts_a_minimal_v3_header() {
        let info = validate(&header(3, 0, 0)).expect("valid");
        assert_eq!(info.version, 3);
        assert_eq!(info.tensor_count, 0);
        assert_eq!(info.alignment, DEFAULT_ALIGNMENT);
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
    fn a_prefix_window_is_incomplete_not_corrupt() {
        let mut bytes = header(3, 0, 1);
        gguf_string(&mut bytes, "general.architecture");
        // The real file is larger than the window that was supplied.
        assert_eq!(
            validate_window(&bytes, bytes.len() as u64 + 1_000),
            Err(GgufError::Incomplete)
        );
    }

    #[test]
    fn reads_architecture_and_file_type() {
        let mut bytes = header(3, 0, 2);
        metadata_string(&mut bytes, "general.architecture", "qwen3");
        metadata_u32(&mut bytes, "general.file_type", 15);

        let info = validate(&bytes).expect("valid");
        assert_eq!(info.architecture.as_deref(), Some("qwen3"));
        assert_eq!(info.file_type, Some(15));
        // An empty tensor table has no unchecked payloads.
        assert_eq!(
            flags(&info),
            FLAG_HAS_ARCHITECTURE | FLAG_HAS_FILE_TYPE | FLAG_TENSOR_BOUNDS_CHECKED
        );
    }

    #[test]
    fn rejects_unknown_value_types_without_allocating() {
        let mut bytes = header(3, 0, 1);
        gguf_string(&mut bytes, "x");
        bytes.extend_from_slice(&99u32.to_le_bytes());
        assert_eq!(validate(&bytes), Err(GgufError::UnsupportedValueType(99)));
    }

    #[test]
    fn rejects_duplicate_metadata_keys() {
        let mut bytes = header(3, 0, 2);
        metadata_string(&mut bytes, "general.architecture", "qwen3");
        metadata_string(&mut bytes, "general.architecture", "llama");
        assert_eq!(validate(&bytes), Err(GgufError::DuplicateKey));
    }

    #[test]
    fn rejects_duplicate_tensor_names() {
        let mut bytes = header(3, 2, 0);
        tensor(&mut bytes, "blk.0.weight", &[4], 0, 0);
        tensor(&mut bytes, "blk.0.weight", &[4], 0, 16);
        assert_eq!(validate(&bytes), Err(GgufError::DuplicateTensor));
    }

    #[test]
    fn rejects_zero_and_oversized_dimensions() {
        let mut bytes = header(3, 1, 0);
        tensor(&mut bytes, "blk.0.weight", &[0], 0, 0);
        assert_eq!(validate(&bytes), Err(GgufError::BadTensor(0)));

        let mut bytes = header(3, 1, 0);
        tensor(&mut bytes, "blk.0.weight", &[MAX_DIM + 1], 0, 0);
        assert_eq!(validate(&bytes), Err(GgufError::BadTensor(0)));
    }

    #[test]
    fn rejects_a_tensor_outside_the_file() {
        let mut bytes = header(3, 1, 0);
        tensor(&mut bytes, "blk.0.weight", &[4], 0, 0);
        let start = align_up(bytes.len() as u64, DEFAULT_ALIGNMENT).expect("align");
        bytes.resize(start as usize, 0);
        // The declared 16-byte F32 tensor has no payload behind it.
        assert_eq!(validate(&bytes), Err(GgufError::TensorOutOfBounds));
    }

    #[test]
    fn rejects_overflow_in_a_known_tensor_payload_size() {
        let mut bytes = header(3, 1, 0);
        // The element count fits in u64, but four bytes per F32 element do not.
        tensor(&mut bytes, "blk.0.weight", &[1 << 40, 1 << 22], 0, 0);
        let start = align_up(bytes.len() as u64, DEFAULT_ALIGNMENT).expect("align");
        bytes.resize(start as usize + 16, 0);
        assert_eq!(validate(&bytes), Err(GgufError::Overflow));
    }

    #[test]
    fn rejects_an_implausible_tensor_type() {
        let mut bytes = header(3, 1, 0);
        tensor(&mut bytes, "blk.0.weight", &[4], MAX_TENSOR_TYPE + 1, 0);
        assert_eq!(
            validate(&bytes),
            Err(GgufError::UnsupportedTensorType(MAX_TENSOR_TYPE + 1))
        );
    }

    #[test]
    fn rejects_misaligned_tensor_offsets() {
        let mut bytes = header(3, 1, 0);
        tensor(&mut bytes, "blk.0.weight", &[4], 0, 3);
        assert_eq!(validate(&bytes), Err(GgufError::BadAlignment(3)));
    }

    #[test]
    fn overflow_in_an_array_count_is_refused() {
        let mut bytes = header(3, 0, 1);
        gguf_string(&mut bytes, "tokenizer.ggml.tokens");
        bytes.extend_from_slice(&9u32.to_le_bytes()); // array
        bytes.extend_from_slice(&0u32.to_le_bytes()); // u8 elements
        bytes.extend_from_slice(&u64::MAX.to_le_bytes());
        assert_eq!(validate(&bytes), Err(GgufError::MetadataOverrun));
    }

    #[test]
    fn a_valid_model_reports_geometry_and_bounds() {
        let info = validate(&valid_model()).expect("valid model");
        assert_eq!(info.architecture.as_deref(), Some("qwen3"));
        assert_eq!(info.tokenizer_model.as_deref(), Some("gpt2"));
        assert!(info.has_chat_template);
        assert_eq!(info.block_count, 1);
        assert_eq!(info.tensor_types, vec![0]);
        assert_eq!(info.tensor_bytes, 16);
        assert_ne!(flags(&info) & FLAG_TENSOR_BOUNDS_CHECKED, 0);
        assert!(!info.is_projector);
        assert!(!info.is_diffusion);
        assert_eq!(compatibility(&info, false) & COMPAT_ERROR_MASK, 0);
    }

    #[test]
    fn clip_is_a_projector_not_a_text_model() {
        let mut bytes = header(3, 1, 1);
        metadata_string(&mut bytes, "general.architecture", "clip");
        tensor(&mut bytes, "v.blk.0.attn_q.weight", &[4], 0, 0);
        let start = align_up(bytes.len() as u64, DEFAULT_ALIGNMENT).expect("align");
        bytes.resize(start as usize + 16, 0);
        let info = validate(&bytes).expect("valid projector");
        assert!(info.is_projector);
        assert_ne!(
            compatibility(&info, false) & COMPAT_ERR_PROJECTOR_AS_TEXT,
            0
        );
        assert_eq!(compatibility(&info, true) & COMPAT_ERR_TEXT_AS_PROJECTOR, 0);
    }

    #[test]
    fn a_text_model_is_not_a_projector() {
        let info = validate(&valid_model()).expect("valid model");
        assert_ne!(compatibility(&info, true) & COMPAT_ERR_TEXT_AS_PROJECTOR, 0);
    }

    #[test]
    fn diffusion_architecture_is_refused_as_text() {
        let mut bytes = header(3, 1, 1);
        metadata_string(&mut bytes, "general.architecture", "flux");
        tensor(&mut bytes, "double_blocks.0.img_attn.q.weight", &[4], 0, 0);
        let start = align_up(bytes.len() as u64, DEFAULT_ALIGNMENT).expect("align");
        bytes.resize(start as usize + 16, 0);
        let info = validate(&bytes).expect("valid diffusion file");
        assert!(info.is_diffusion);
        assert_ne!(
            compatibility(&info, false) & COMPAT_ERR_DIFFUSION_AS_TEXT,
            0
        );
    }

    #[test]
    fn unsupported_quantization_is_reported() {
        let mut info = GgufInfo {
            file_type: Some(MAX_FILE_TYPE + 1),
            tensor_count: 1,
            architecture: Some("qwen3".into()),
            tokenizer_model: Some("gpt2".into()),
            has_chat_template: true,
            tensor_bounds_checked: true,
            ..GgufInfo::default()
        };
        assert_ne!(
            compatibility(&info, false) & COMPAT_ERR_UNSUPPORTED_QUANTIZATION,
            0
        );
        info.file_type = Some(40); // LittleBit Q1_0
        assert_eq!(
            compatibility(&info, false) & COMPAT_ERR_UNSUPPORTED_QUANTIZATION,
            0
        );
        // Old but real, and retired/absent GGML slots are not treated alike.
        assert!(file_type_supported(4)); // Q4_1_SOME_F16
        for retired in [5u32, 6, 33, 34, 35] {
            assert!(!file_type_supported(retired), "file_type={retired}");
        }
    }

    #[test]
    fn custom_tensor_type_is_not_guessed_but_is_allowed() {
        let mut bytes = header(3, 1, 0);
        // The pinned engine assigns Q1_0 tensor type 41 and file type 40.
        tensor(&mut bytes, "blk.0.weight", &[256], 41, 0);
        let start = align_up(bytes.len() as u64, DEFAULT_ALIGNMENT).expect("align");
        bytes.resize(start as usize + 1, 0);
        let info = validate(&bytes).expect("custom type is allowed");
        assert_eq!(flags(&info) & FLAG_TENSOR_BOUNDS_CHECKED, 0);
        assert_ne!(
            compatibility(&info, false) & COMPAT_WARN_TENSOR_BOUNDS_UNCHECKED,
            0
        );
    }

    #[test]
    fn truncated_fixed_header_is_reported_not_panicked() {
        assert_eq!(validate(&[0x47, 0x47]), Err(GgufError::Truncated));
        assert_eq!(validate(&[]), Err(GgufError::Truncated));
    }
}
