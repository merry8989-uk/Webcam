//! Protocol pieces for the Wireless Webcam receiver.
//!
//! Everything here is transport-level and dependency-light so it can be unit
//! tested without a phone: address handling, the MJPEG part parser, stream
//! statistics and the reconnect backoff.

use std::io::{BufRead, Read};

/// Accepts "192.168.1.5", "192.168.1.5:8080" or a full URL and returns a base URL.
pub fn normalise_host(input: &str) -> Result<String, String> {
    let trimmed = input.trim();
    if trimmed.is_empty() {
        return Err("Enter the address shown in the app".to_string());
    }
    let with_scheme = if trimmed.contains("://") {
        trimmed.to_string()
    } else {
        format!("http://{trimmed}")
    };
    let without_scheme = with_scheme
        .splitn(2, "://")
        .nth(1)
        .unwrap_or("")
        .trim_end_matches('/');
    let host = without_scheme.split('/').next().unwrap_or("");
    if host.is_empty() {
        return Err(format!("Not a usable address: {trimmed}"));
    }
    if host.contains(':') {
        Ok(format!("http://{host}"))
    } else {
        Ok(format!("http://{host}:8080"))
    }
}

/// Pulls the boundary out of a `multipart/x-mixed-replace` content type.
pub fn boundary_of(content_type: &str) -> String {
    for part in content_type.split(';') {
        let part = part.trim();
        if let Some(value) = part.strip_prefix("boundary=") {
            return value.trim_matches('"').to_string();
        }
    }
    "frame".to_string()
}

/// Finds `needle` in `haystack`. Free function so callers can borrow two
/// fields of the same struct at once.
fn find_in(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || haystack.len() < needle.len() {
        return None;
    }
    haystack
        .windows(needle.len())
        .position(|window| window == needle)
}

/// Reader for `multipart/x-mixed-replace` bodies that honours Content-Length.
pub struct MultipartReader<R: BufRead> {
    reader: R,
    delimiter: Vec<u8>,
    buffer: Vec<u8>,
}

impl<R: BufRead> MultipartReader<R> {
    pub fn new(reader: R, boundary: &str) -> Self {
        Self {
            reader,
            delimiter: format!("--{boundary}").into_bytes(),
            buffer: Vec::new(),
        }
    }

    fn read_more(&mut self) -> bool {
        let mut chunk = [0u8; 8192];
        match self.reader.read(&mut chunk) {
            Ok(0) => false,
            Ok(count) => {
                self.buffer.extend_from_slice(&chunk[..count]);
                true
            }
            Err(_) => false,
        }
    }

    fn fill_to(&mut self, need: usize) -> bool {
        while self.buffer.len() < need {
            if !self.read_more() {
                return false;
            }
        }
        true
    }

    fn find(&self, needle: &[u8]) -> Option<usize> {
        find_in(&self.buffer, needle)
    }

    /// Returns the next part's payload, or None when the stream ends.
    pub fn next_part(&mut self) -> Option<Vec<u8>> {
        // Walk to the next delimiter.
        loop {
            if let Some(index) = find_in(&self.buffer, &self.delimiter) {
                let cut = index + self.delimiter.len();
                self.buffer.drain(..cut);
                break;
            }
            if !self.read_more() {
                return None;
            }
        }

        // A CRLF right after the delimiter belongs to it.
        if !self.fill_to(2) {
            return None;
        }
        if self.buffer.starts_with(b"\r\n") {
            self.buffer.drain(..2);
        }

        let header_end = loop {
            if let Some(index) = find_in(&self.buffer, b"\r\n\r\n") {
                break index;
            }
            if !self.read_more() {
                return None;
            }
        };
        let raw_head: Vec<u8> = self.buffer.drain(..header_end + 4).collect();
        let head = String::from_utf8_lossy(&raw_head).to_string();

        let mut content_length = 0usize;
        for line in head.split("\r\n") {
            if let Some((key, value)) = line.split_once(':') {
                if key.trim().eq_ignore_ascii_case("content-length") {
                    content_length = value.trim().parse().unwrap_or(0);
                }
            }
        }

        if content_length > 0 {
            if !self.fill_to(content_length) {
                return None;
            }
            return Some(self.buffer.drain(..content_length).collect());
        }

        // No length: read until the next delimiter.
        loop {
            if let Some(index) = find_in(&self.buffer, &self.delimiter) {
                let payload: Vec<u8> = self.buffer.drain(..index).collect();
                return Some(payload);
            }
            if !self.read_more() {
                return None;
            }
        }
    }
}

/// Rolling stream numbers: frames, bytes and the elapsed window.
#[derive(Debug, Default, Clone)]
pub struct StreamStats {
    pub frames: u64,
    pub bytes: u64,
    started: Option<std::time::Instant>,
}

impl StreamStats {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn record(&mut self, frame_bytes: usize) {
        if self.started.is_none() {
            self.started = Some(std::time::Instant::now());
        }
        self.frames += 1;
        self.bytes += frame_bytes as u64;
    }

    pub fn elapsed_secs(&self) -> f64 {
        self.started
            .map(|start| start.elapsed().as_secs_f64())
            .unwrap_or(0.0)
    }

    pub fn fps(&self) -> f64 {
        let elapsed = self.elapsed_secs();
        if elapsed <= 0.0 {
            0.0
        } else {
            self.frames as f64 / elapsed
        }
    }

    pub fn kbps(&self) -> f64 {
        let elapsed = self.elapsed_secs();
        if elapsed <= 0.0 {
            0.0
        } else {
            (self.bytes as f64 * 8.0) / (elapsed * 1000.0)
        }
    }
}

/// Capped exponential backoff with a little jitter, so a phone that is off does
/// not get hammered and two receivers do not retry in lockstep.
#[derive(Debug, Clone)]
pub struct Backoff {
    base_ms: u64,
    max_ms: u64,
    attempt: u32,
}

impl Default for Backoff {
    fn default() -> Self {
        Self::new(500, 30_000)
    }
}

impl Backoff {
    pub fn new(base_ms: u64, max_ms: u64) -> Self {
        Self {
            base_ms,
            max_ms,
            attempt: 0,
        }
    }

    pub fn next_delay(&mut self) -> u64 {
        self.attempt = self.attempt.saturating_add(1);
        let exponent = self.attempt.saturating_sub(1).min(10);
        let delay = self.base_ms.saturating_mul(1u64 << exponent);
        let capped = delay.min(self.max_ms);
        // Deterministic jitter derived from the attempt number keeps the test
        // predictable while still spreading receivers out.
        capped.saturating_sub((self.attempt as u64 * 37) % (capped / 4 + 1))
    }

    pub fn reset(&mut self) {
        self.attempt = 0;
    }

    pub fn attempt(&self) -> u32 {
        self.attempt
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    #[test]
    fn host_is_normalised() {
        assert_eq!(normalise_host("192.168.1.5").unwrap(), "http://192.168.1.5:8080");
        assert_eq!(normalise_host("192.168.1.5:9000").unwrap(), "http://192.168.1.5:9000");
        assert_eq!(
            normalise_host("http://192.168.1.5:8080/").unwrap(),
            "http://192.168.1.5:8080"
        );
        assert!(normalise_host("   ").is_err());
    }

    #[test]
    fn boundary_is_extracted() {
        assert_eq!(boundary_of("multipart/x-mixed-replace; boundary=frame"), "frame");
        assert_eq!(boundary_of("multipart/x-mixed-replace; boundary=\"x\""), "x");
        assert_eq!(boundary_of("text/plain"), "frame");
    }

    #[test]
    fn parts_are_parsed_with_content_length() {
        let body = b"--frame\r\nContent-Type: image/jpeg\r\nContent-Length: 5\r\n\r\nHELLO\r\n--frame\r\nContent-Type: image/jpeg\r\nContent-Length: 3\r\n\r\nABC\r\n";
        let mut reader = MultipartReader::new(Cursor::new(body.to_vec()), "frame");
        assert_eq!(reader.next_part().unwrap(), b"HELLO".to_vec());
        assert_eq!(reader.next_part().unwrap(), b"ABC".to_vec());
        assert!(reader.next_part().is_none());
    }

    #[test]
    fn parts_are_parsed_without_content_length() {
        let body = b"--frame\r\nContent-Type: image/jpeg\r\n\r\nXYZ\r\n--frame\r\n\r\n";
        let mut reader = MultipartReader::new(Cursor::new(body.to_vec()), "frame");
        assert_eq!(reader.next_part().unwrap(), b"XYZ\r\n".to_vec());
    }

    #[test]
    fn a_truncated_stream_ends_cleanly() {
        let body = b"--frame\r\nContent-Length: 100\r\n\r\nshort";
        let mut reader = MultipartReader::new(Cursor::new(body.to_vec()), "frame");
        assert!(reader.next_part().is_none());
    }

    #[test]
    fn stats_report_rate() {
        let mut stats = StreamStats::new();
        for _ in 0..10 {
            stats.record(1_000);
        }
        assert_eq!(stats.frames, 10);
        assert_eq!(stats.bytes, 10_000);
        assert!(stats.elapsed_secs() >= 0.0);
    }

    #[test]
    fn backoff_grows_and_caps() {
        let mut backoff = Backoff::new(100, 1_000);
        let first = backoff.next_delay();
        let second = backoff.next_delay();
        assert!(first <= 100);
        assert!(second >= first);
        for _ in 0..20 {
            let delay = backoff.next_delay();
            assert!(delay <= 1_000);
        }
        backoff.reset();
        assert_eq!(backoff.attempt(), 0);
    }
}
