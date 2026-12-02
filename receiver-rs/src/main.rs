//! `webcam-recv` — headless receiver for Wireless Webcam.
//!
//! Pairs with the phone, then either prints state, measures the stream, or
//! writes the newest frame to disk so another tool (OBS, a virtual-camera
//! bridge, a CI job) can pick it up. The GUI receiver in `../windows` uses the
//! same protocol; this binary is for scripts, servers and diagnostics.
//!
//!   webcam-recv pair   --host 192.168.1.5:8080 --code 123456 --name "Studio PC"
//!   webcam-recv state  --host 192.168.1.5:8080 --token <token>
//!   webcam-recv stream --host 192.168.1.5:8080 --token <token> --out frames
//!   webcam-recv bench  --host 192.168.1.5:8080 --token <token> --seconds 10

use std::io::{BufReader, Write};
use std::process::ExitCode;
use std::time::{Duration, Instant};

use webcam_recv::{boundary_of, normalise_host, Backoff, MultipartReader, StreamStats};

struct Options {
    host: String,
    token: Option<String>,
    code: Option<String>,
    name: String,
    out: Option<String>,
    seconds: u64,
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.is_empty() {
        usage();
        return ExitCode::FAILURE;
    }
    let command = args[0].clone();
    let options = match parse_options(&args[1..]) {
        Ok(options) => options,
        Err(message) => {
            eprintln!("error: {message}");
            return ExitCode::FAILURE;
        }
    };

    let result = match command.as_str() {
        "pair" => pair(&options),
        "state" => state(&options),
        "stream" => stream(&options),
        "bench" => bench(&options),
        "help" | "--help" | "-h" => {
            usage();
            Ok(())
        }
        other => Err(format!("unknown command: {other}")),
    };

    match result {
        Ok(()) => ExitCode::SUCCESS,
        Err(message) => {
            eprintln!("error: {message}");
            ExitCode::FAILURE
        }
    }
}

fn usage() {
    println!(
        "webcam-recv 2.0.0 — headless receiver for Wireless Webcam\n\n\
         USAGE:\n  \
         webcam-recv pair   --host <addr> --code <6 digits> [--name <device>]\n  \
         webcam-recv state  --host <addr> --token <token>\n  \
         webcam-recv stream --host <addr> --token <token> [--out <dir>]\n  \
         webcam-recv bench  --host <addr> --token <token> [--seconds <n>]\n\n\
         The address is the one the phone shows, for example 192.168.1.5:8080."
    );
}

fn parse_options(args: &[String]) -> Result<Options, String> {
    let mut host = String::new();
    let mut token = None;
    let mut code = None;
    let mut name = "Headless receiver".to_string();
    let mut out = None;
    let mut seconds = 10u64;

    let mut index = 0;
    while index < args.len() {
        let key = args[index].as_str();
        let value = args.get(index + 1).cloned().unwrap_or_default();
        match key {
            "--host" => host = value,
            "--token" => token = Some(value),
            "--code" => code = Some(value),
            "--name" => name = value,
            "--out" => out = Some(value),
            "--seconds" => {
                seconds = value
                    .parse()
                    .map_err(|_| "--seconds needs a number".to_string())?
            }
            other => return Err(format!("unknown option: {other}")),
        }
        index += 2;
    }

    let host = normalise_host(&host)?;
    Ok(Options {
        host,
        token,
        code,
        name,
        out,
        seconds,
    })
}

fn require_token(options: &Options) -> Result<String, String> {
    options
        .token
        .clone()
        .ok_or_else(|| "this command needs --token (run `pair` first)".to_string())
}

fn pair(options: &Options) -> Result<(), String> {
    let code = options
        .code
        .clone()
        .ok_or_else(|| "pair needs --code, the 6 digits shown on the phone".to_string())?;
    let body = serde_json::json!({ "code": code, "device": options.name });
    let response = ureq::post(&format!("{}/api/v2/pair", options.host))
        .set("Content-Type", "application/json")
        .send_string(&body.to_string())
        .map_err(|error| match error {
            ureq::Error::Status(status, response) => {
                format!("pairing failed ({status}): {}", response.into_string().unwrap_or_default())
            }
            other => format!("pairing failed: {other}"),
        })?;

    let json: serde_json::Value = response
        .into_json()
        .map_err(|error| format!("unreadable answer: {error}"))?;
    let token = json
        .get("token")
        .and_then(|value| value.as_str())
        .ok_or_else(|| "the phone did not return a token".to_string())?;

    println!("paired with {}", options.host);
    println!("device: {}", json.get("deviceName").and_then(|v| v.as_str()).unwrap_or(""));
    println!("token:  {token}");
    println!("\nKeep this token: it expires, and stopping the webcam revokes it.");
    Ok(())
}

fn state(options: &Options) -> Result<(), String> {
    let token = require_token(options)?;
    let response = ureq::get(&format!("{}/api/v2/state", options.host))
        .set("Authorization", &format!("Bearer {token}"))
        .call()
        .map_err(|error| describe(error))?;
    let json: serde_json::Value = response
        .into_json()
        .map_err(|error| format!("unreadable answer: {error}"))?;
    println!("{}", serde_json::to_string_pretty(&json).unwrap_or_default());
    Ok(())
}

fn stream(options: &Options) -> Result<(), String> {
    let token = require_token(options)?;
    let mut backoff = Backoff::default();
    let mut stats = StreamStats::new();

    loop {
        match open_stream(options, &token) {
            Ok(mut parts) => {
                backoff.reset();
                while let Some(frame) = parts.next_part() {
                    stats.record(frame.len());
                    if let Some(directory) = options.out.as_deref() {
                        write_frame(directory, &frame)?;
                    }
                    if stats.frames % 30 == 0 {
                        println!(
                            "{:.1} fps, {:.0} kbps, {} frames",
                            stats.fps(),
                            stats.kbps(),
                            stats.frames
                        );
                    }
                }
                eprintln!("stream ended, reconnecting");
            }
            Err(message) => eprintln!("{message}"),
        }

        let delay = backoff.next_delay();
        eprintln!("retrying in {delay} ms");
        std::thread::sleep(Duration::from_millis(delay));
    }
}

fn bench(options: &Options) -> Result<(), String> {
    let token = require_token(options)?;
    let mut stats = StreamStats::new();
    let mut parts = open_stream(options, &token)?;
    let deadline = Instant::now() + Duration::from_secs(options.seconds.max(1));

    while Instant::now() < deadline {
        match parts.next_part() {
            Some(frame) => stats.record(frame.len()),
            None => break,
        }
    }

    println!("measured {} frames", stats.frames);
    println!("duration     {:.2} s", stats.elapsed_secs());
    println!("rate         {:.1} fps", stats.fps());
    println!("throughput   {:.0} kbps", stats.kbps());
    if stats.frames == 0 {
        return Err("no frames arrived".to_string());
    }
    Ok(())
}

fn open_stream(
    options: &Options,
    token: &str,
) -> Result<MultipartReader<BufReader<Box<dyn std::io::Read + Send + Sync>>>, String> {
    let response = ureq::get(&format!("{}/api/v2/stream/video", options.host))
        .set("Authorization", &format!("Bearer {token}"))
        .call()
        .map_err(describe)?;
    let boundary = boundary_of(&response.header("content-type").unwrap_or(""));
    let reader: Box<dyn std::io::Read + Send + Sync> = Box::new(response.into_reader());
    Ok(MultipartReader::new(BufReader::new(reader), &boundary))
}

fn write_frame(directory: &str, frame: &[u8]) -> Result<(), String> {
    std::fs::create_dir_all(directory)
        .map_err(|error| format!("cannot create {directory}: {error}"))?;
    let path = format!("{directory}/latest.jpg");
    let temporary = format!("{directory}/latest.jpg.part");
    std::fs::write(&temporary, frame).map_err(|error| format!("cannot write frame: {error}"))?;
    std::fs::rename(&temporary, &path).map_err(|error| format!("cannot publish frame: {error}"))?;
    Ok(())
}

fn describe(error: ureq::Error) -> String {
    match error {
        ureq::Error::Status(401, _) => "not authorised: pair again for a fresh token".to_string(),
        ureq::Error::Status(status, response) => {
            format!("phone answered {status}: {}", response.into_string().unwrap_or_default())
        }
        other => format!("connection failed: {other}"),
    }
}

#[allow(dead_code)]
fn flush_stdout() {
    let _ = std::io::stdout().flush();
}
