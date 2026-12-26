//! Ctrlio server: console front-end for the server core (the GUI will reuse `glp`).
//!   ctrlio-server [--port N] [--name NAME] [--pair] [--dry-run] [--data DIR]
use glp::backend::{InputBackend, Recorder};
use glp::server::{Config, Server, ServerEvent, Store};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

fn main() {
    let mut cfg = Config::default();
    if let Ok(h) = std::env::var("COMPUTERNAME") {
        cfg.name = h;
    }
    let mut pair = false;
    let mut dry = false;
    let mut replace = false;
    let mut data = glp::default_data_dir();
    let mut args = std::env::args().skip(1);
    while let Some(a) = args.next() {
        match a.as_str() {
            "--port" => cfg.port = args.next().and_then(|v| v.parse().ok()).expect("--port needs a number"),
            "--name" => cfg.name = args.next().expect("--name needs a value"),
            "--data" => data = args.next().expect("--data needs a path").into(),
            "--pair" => pair = true,
            "--dry-run" => dry = true,
            "--replace" => replace = true,
            _ => {
                eprintln!("usage: ctrlio-server [--port N] [--name NAME] [--data DIR] [--pair] [--dry-run] [--replace]");
                return;
            }
        }
    }

    #[cfg(windows)]
    if let Some(o) = glp::procs::udp_port_owner(cfg.port) {
        if o.is_ctrlio() && replace {
            println!("  closing the Ctrlio that is already running ({} · PID {})...", o.exe, o.pid);
            if !(glp::procs::terminate(o.pid) && glp::procs::wait_free(cfg.port, 3000)) {
                eprintln!("could not close it; close it yourself and try again");
                std::process::exit(1);
            }
        } else if o.is_ctrlio() {
            eprintln!("Ctrlio is already running ({} · PID {}) and is using UDP port {}.\nClose it, or start this one with --replace to close it first.", o.exe, o.pid, cfg.port);
            std::process::exit(1);
        } else {
            eprintln!("UDP port {} is in use by {} (PID {}). Close it or choose another port with --port.", cfg.port, if o.exe.is_empty() { "another program" } else { &o.exe }, o.pid);
            std::process::exit(1);
        }
    }
    let store = Store::open(data.clone()).expect("cannot open data directory");
    let backend: Box<dyn InputBackend> = if dry {
        Box::new(Recorder { print: true, ..Default::default() })
    } else {
        make_backend()
    };
    let mut server = Server::new(cfg.clone(), store, backend);
    banner(&cfg.name, cfg.port, &data, dry);
    if pair {
        let code = server.start_pairing(0);
        println!("  {B}Pairing code{R}  {C}{} {}{R}   {D}valid {} s, single use{R}", &code[..3], &code[3..], cfg.pairing_ttl_ms / 1000);
        println!("  {D}Enter it in the Ctrlio app: Menu > By address.{R}\n");
    } else {
        println!("  {D}Run with --pair to show a pairing code, or use the Ctrlio server window.{R}\n");
    }
    println!("  {D}Waiting for phones. Press Ctrl+C to stop; every held key is released first.{R}\n");
    let server = Arc::new(Mutex::new(server));
    let stop = Arc::new(AtomicBool::new(false));

    // Print events from a side thread.
    {
        let (s, st) = (server.clone(), stop.clone());
        std::thread::spawn(move || {
            while !st.load(Ordering::Relaxed) {
                for e in s.lock().unwrap().drain_events() {
                    match e {
                        ServerEvent::Paired { name } => println!("  {G}+ paired{R}        {name}"),
                        ServerEvent::Connected { name, slot } => println!("  {G}● connected{R}     {name}  {D}(player {}){R}", slot + 1),
                        ServerEvent::Released { name } => println!("  {Y}! signal lost{R}   {name}: inputs released"),
                        ServerEvent::Disconnected { name, reason } => println!("  {D}○ disconnected  {name} ({reason}){R}"),
                        ServerEvent::Rejected { reason } => println!("  {Y}! refused{R}       reason {reason}"),
                    }
                }
                std::thread::sleep(Duration::from_millis(100));
            }
        });
    }
    install_ctrl_c(stop.clone());
    if let Err(e) = glp::udp::run(server, stop) {
        eprintln!("server error: {e}");
    }
}

#[cfg(windows)]
fn make_backend() -> Box<dyn InputBackend> {
    let (b, warn) = glp::win::WindowsBackend::new();
    if let Some(w) = warn {
        eprintln!("warning: {w}");
    }
    Box::new(b)
}
#[cfg(not(windows))]
fn make_backend() -> Box<dyn InputBackend> {
    eprintln!("warning: no OS backend on this platform, using dry-run");
    Box::new(Recorder { print: true, ..Default::default() })
}

/// Ctrl-C / console close must stop the loop so `udp::run` releases every held input.
/// (Keys pressed through SendInput stay down after the process dies, so exiting abruptly would
/// leave them stuck.)
#[cfg(windows)]
fn install_ctrl_c(stop: Arc<AtomicBool>) {
    use std::sync::OnceLock;
    use windows::Win32::Foundation::BOOL;
    use windows::Win32::System::Console::SetConsoleCtrlHandler;
    static FLAG: OnceLock<Arc<AtomicBool>> = OnceLock::new();
    unsafe extern "system" fn handler(_: u32) -> BOOL {
        if let Some(f) = FLAG.get() {
            f.store(true, Ordering::Relaxed);
        }
        std::thread::sleep(Duration::from_millis(1500)); // give the loop time to release inputs
        BOOL(1)
    }
    let _ = FLAG.set(stop);
    unsafe {
        let _ = SetConsoleCtrlHandler(Some(handler), true);
    }
}
#[cfg(not(windows))]
fn install_ctrl_c(_stop: Arc<AtomicBool>) {}

const R: &str = "\x1b[0m";
const B: &str = "\x1b[1m";
const D: &str = "\x1b[2m";
const G: &str = "\x1b[92m";
const Y: &str = "\x1b[93m";
const C: &str = "\x1b[96;1m";

fn banner(name: &str, port: u16, data: &std::path::Path, dry: bool) {
    #[cfg(windows)]
    enable_ansi();
    println!();
    for l in [
        r"  ____ _        _ _       ",
        r" / ___| |_ _ __| (_) ___  ",
        r"| |   | __| '__| | |/ _ \ ",
        r"| |___| |_| |  | | | (_) |",
        r" \____|\__|_|  |_|_|\___/ ",
    ] {
        println!("  {C}{l}{R}");
    }
    println!("  {D}Turn your phone into a controller, keyboard and mouse.{R}\n");
    println!("  {B}Computer{R}   {name}");
    println!("  {B}Listening{R}  UDP {port}   {D}(local network only){R}");
    println!("  {B}Mode{R}       {}", if dry { "dry run: inputs are printed, not sent" } else { "live" });
    println!("  {B}Data{R}       {}   {D}(keys of paired phones only){R}\n", data.display());
}

#[cfg(windows)]
fn enable_ansi() {
    use windows::Win32::System::Console::{GetConsoleMode, GetStdHandle, SetConsoleMode, ENABLE_VIRTUAL_TERMINAL_PROCESSING, STD_OUTPUT_HANDLE};
    unsafe {
        if let Ok(h) = GetStdHandle(STD_OUTPUT_HANDLE) {
            let mut m = Default::default();
            if GetConsoleMode(h, &mut m).is_ok() {
                let _ = SetConsoleMode(h, m | ENABLE_VIRTUAL_TERMINAL_PROCESSING);
            }
        }
    }
}
