// Ctrlio server GUI. Thin front-end over the `glp` core (same code the console server uses).
//   ctrlio-gui [--tab devices|tester|pair|trusted|settings] [--pair] [--minimized]
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod hotkey;
mod tester;

use eframe::egui::{self, Color32, RichText, Sense, Stroke, Vec2};
use glp::backend::{InputBackend, PadState};
use glp::proto::hid_name;
use glp::server::{Config, Server, ServerEvent, SessionInfo, Store};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

const ACCENT: Color32 = Color32::from_rgb(108, 140, 255);
const GOOD: Color32 = Color32::from_rgb(102, 187, 106);
const WARN: Color32 = Color32::from_rgb(255, 202, 40);
const BAD: Color32 = Color32::from_rgb(239, 83, 80);
const CARD: Color32 = Color32::from_rgb(23, 27, 34);
const BG: Color32 = Color32::from_rgb(15, 18, 23);
const BAR: Color32 = Color32::from_rgb(19, 23, 29);
const LINE: Color32 = Color32::from_rgb(40, 46, 57);
const RUN_KEY: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";

fn default_hotkey() -> u32 {
    0x7B
}

#[derive(Clone, Serialize, Deserialize, PartialEq)]
struct Settings {
    name: String,
    port: u16,
    max_devices: usize,
    watchdog_ms: u64,
    dead_ms: u64,
    start_server_on_launch: bool,
    #[serde(default = "default_hotkey")]
    panic_hotkey_vk: u32,
    #[serde(default = "yes")]
    sound_to_phones: bool,
    /// "Phones only": mute the PC output while a phone plays its sound.
    #[serde(default)]
    sound_phones_only: bool,
}
fn yes() -> bool {
    true
}
impl Default for Settings {
    fn default() -> Self {
        let d = Config::default();
        Settings {
            name: std::env::var("COMPUTERNAME").unwrap_or(d.name),
            port: d.port,
            max_devices: d.max_devices,
            watchdog_ms: d.watchdog_ms,
            dead_ms: d.dead_ms,
            start_server_on_launch: true,
            panic_hotkey_vk: default_hotkey(),
            sound_to_phones: true,
            sound_phones_only: false,
        }
    }
}
impl Settings {
    fn to_config(&self) -> Config {
        Config { name: self.name.clone(), port: self.port, max_devices: self.max_devices, watchdog_ms: self.watchdog_ms, dead_ms: self.dead_ms, audio_to_phones: self.sound_to_phones, audio_mute_pc: self.sound_phones_only, ..Config::default() }
    }
}

#[derive(PartialEq, Clone, Copy)]
enum Tab {
    Devices,
    Tester,
    Pair,
    Trusted,
    Settings,
}

struct App {
    logo: Option<egui::TextureHandle>,
    data_dir: PathBuf,
    settings: Settings,
    edit: Settings,
    server: Arc<Mutex<Server>>,
    stop: Arc<AtomicBool>,
    thread: Option<JoinHandle<std::io::Result<()>>>,
    run_error: Option<String>,
    /// Another Ctrlio already holds the port: offered to the user to close it.
    conflict: Option<glp::procs::Owner>,
    backend_warning: Option<String>,
    tab: Tab,
    tester: tester::Tester,
    log: Vec<(u64, String, Color32)>,
    ips: Vec<(String, String)>, // (label, ip)
    ip_choice: usize,
    revoke_armed: Option<String>,
    started: Instant,
    copied: Option<Instant>,
    hotkey: hotkey::Hotkey,
    hotkey_seen: u32,
    autostart: bool,
    start_minimized: bool,
    shot: Option<String>,
    shot_after: u32,
    frame: u32,
}

fn make_backend() -> (Box<dyn InputBackend>, Option<String>) {
    #[cfg(windows)]
    {
        let (b, w) = glp::win::WindowsBackend::new();
        (Box::new(b), w)
    }
    #[cfg(not(windows))]
    {
        (Box::new(glp::backend::Recorder::default()), Some("No OS backend on this platform (inputs are not sent).".into()))
    }
}

fn list_ips() -> Vec<(String, String)> {
    let mut v: Vec<(String, String)> = local_ip_address::list_afinet_netifas()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|(n, ip)| match ip {
            std::net::IpAddr::V4(a) if !a.is_loopback() && !a.is_link_local() => Some((format!("{n}  ({a})"), a.to_string())),
            _ => None,
        })
        .collect();
    // Best guess first: real Wi-Fi/Ethernet on a private range. Virtual adapters (VMware, Hyper-V,
    // WSL, VirtualBox, Docker, VPN...) are listed last because a phone can never reach them.
    const VIRTUAL: [&str; 10] = ["vmware", "virtual", "vethernet", "vbox", "hyper-v", "wsl", "docker", "tailscale", "bluetooth", "loopback"];
    v.sort_by_key(|(label, ip)| {
        let l = label.to_lowercase();
        let virt = VIRTUAL.iter().any(|k| l.contains(k));
        let private = ip.starts_with("192.168.") || ip.starts_with("10.") || ip.starts_with("172.");
        let wifi = l.contains("wi-fi") || l.contains("wlan") || l.contains("wireless") || l.contains("ethernet");
        (virt, !private, !wifi)
    });
    v
}

fn autostart_enabled() -> bool {
    std::process::Command::new("reg").args(["query", RUN_KEY, "/v", "Ctrlio"]).output().map_or(false, |o| o.status.success())
}

fn set_autostart(on: bool) -> bool {
    let mut c = std::process::Command::new("reg");
    if on {
        let exe = std::env::current_exe().map(|p| p.display().to_string()).unwrap_or_default();
        c.args(["add", RUN_KEY, "/v", "Ctrlio", "/t", "REG_SZ", "/d", &format!("\"{exe}\" --minimized"), "/f"]);
    } else {
        c.args(["delete", RUN_KEY, "/v", "Ctrlio", "/f"]); let _ = std::process::Command::new("reg").args(["delete", RUN_KEY, "/v", "GamepadLink", "/f"]).output();
    }
    c.output().map_or(false, |o| o.status.success())
}

impl App {
    /// The panic shortcut that is really registered (falls back if another program owns the chosen one).
    fn live_hotkey(&self) -> u32 {
        match self.hotkey.active.load(Ordering::Relaxed) {
            0 => self.settings.panic_hotkey_vk,
            k => k,
        }
    }

    fn new(initial_tab: Option<Tab>, pair_now: bool) -> App {
        let data_dir = std::env::var("GLP_DATA_DIR").map(PathBuf::from).unwrap_or_else(|_| glp::default_data_dir());
        let settings: Settings = std::fs::read_to_string(data_dir.join("settings.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default();
        let store = Store::open(data_dir.clone()).expect("cannot open data directory");
        let (backend, backend_warning) = make_backend();
        let server = Arc::new(Mutex::new(Server::new(settings.to_config(), store, backend)));
        let hotkey = hotkey::Hotkey::register(server.clone(), settings.panic_hotkey_vk);
        let mut app = App {
            logo: None,
            data_dir,
            edit: settings.clone(),
            settings,
            server,
            stop: Arc::new(AtomicBool::new(false)),
            thread: None,
            run_error: None,
            conflict: None,
            backend_warning,
            tab: initial_tab.unwrap_or(Tab::Devices),
            tester: tester::Tester::default(),
            shot: None,
            shot_after: 30,
            frame: 0,
            log: vec![],
            ips: list_ips(),
            ip_choice: 0,
            revoke_armed: None,
            started: Instant::now(),
            copied: None,
            hotkey,
            hotkey_seen: 0,
            autostart: autostart_enabled(),
            start_minimized: false,
        };
        if app.settings.start_server_on_launch || pair_now {
            app.start();
        }
        if pair_now {
            let code = {
                let mut s = app.server.lock().unwrap();
                let now = s.elapsed_ms();
                s.start_pairing(now)
            };
            app.say(format!("pairing window opened (code {code})"), ACCENT);
            if initial_tab.is_none() {
                app.tab = Tab::Pair;
            }
        }
        app
    }

    fn running(&self) -> bool {
        self.thread.as_ref().map_or(false, |t| !t.is_finished())
    }

    fn start(&mut self) {
        if self.running() {
            return;
        }
        self.run_error = None;
        self.conflict = None;
        #[cfg(windows)]
        if let Some(o) = glp::procs::udp_port_owner(self.settings.port) {
            if o.is_ctrlio() {
                self.conflict = Some(o);
            } else {
                let who = if o.exe.is_empty() { format!("another program (PID {})", o.pid) } else { format!("{} (PID {})", o.exe, o.pid) };
                self.run_error = Some(format!("UDP port {} is in use by {who}. Close it, or change the port in Settings.", self.settings.port));
            }
            return;
        }
        self.stop = Arc::new(AtomicBool::new(false));
        let (s, st) = (self.server.clone(), self.stop.clone());
        self.thread = Some(std::thread::spawn(move || glp::udp::run(s, st)));
        self.say(format!("server starting on UDP {}", self.settings.port), Color32::GRAY);
    }

    fn stop_server(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(t) = self.thread.take() {
            let _ = t.join(); // udp::run releases every input before returning
        }
        self.say("server stopped (all inputs released)".into(), Color32::GRAY);
    }

    fn say(&mut self, s: String, c: Color32) {
        self.log.push((self.started.elapsed().as_secs(), s, c));
        if self.log.len() > 500 {
            self.log.remove(0);
        }
    }

    fn apply_settings(&mut self) {
        let was = self.running();
        if was {
            self.stop_server();
        }
        let hotkey_changed = self.edit.panic_hotkey_vk != self.settings.panic_hotkey_vk;
        self.settings = self.edit.clone();
        self.server.lock().unwrap().cfg = self.settings.to_config();
        if let Ok(t) = serde_json::to_string_pretty(&self.settings) {
            let _ = std::fs::write(self.data_dir.join("settings.json"), t);
        }
        if hotkey_changed {
            // a changed hotkey is a different key, so the new registration cannot collide with the old one
            self.hotkey = hotkey::Hotkey::register(self.server.clone(), self.settings.panic_hotkey_vk);
            self.hotkey_seen = 0;
        }
        if was {
            self.start();
        }
    }

    fn poll(&mut self) {
        // surface a failed start (port busy, firewall...) instead of silently showing "stopped"
        if self.thread.as_ref().map_or(false, |t| t.is_finished()) {
            if let Some(t) = self.thread.take() {
                match t.join() {
                    Ok(Err(e)) => {
                        self.run_error = Some(format!("Could not listen on UDP port {}: {e}", self.settings.port));
                        self.say(format!("ERROR: {e}"), BAD);
                    }
                    Err(_) => self.run_error = Some("server thread crashed".into()),
                    _ => {}
                }
            }
        }
        let fired = self.hotkey.fired.load(Ordering::Relaxed);
        if fired != self.hotkey_seen {
            self.hotkey_seen = fired;
            self.say(format!("{}: all inputs released", hotkey::label(self.live_hotkey())), BAD);
        }
        let events = self.server.lock().unwrap().drain_events();
        for e in events {
            let (m, c) = match e {
                ServerEvent::Paired { name } => (format!("paired new device: {name}"), ACCENT),
                ServerEvent::Connected { name, slot } => (format!("{name} connected (pad slot {slot})"), GOOD),
                ServerEvent::Released { name } => (format!("{name}: no packets, watchdog released all inputs"), WARN),
                ServerEvent::Disconnected { name, reason } => (format!("{name} disconnected ({reason})"), Color32::GRAY),
                ServerEvent::Rejected { reason } => (
                    format!(
                        "connection refused: {}",
                        match reason {
                            1 => "wrong or expired pairing code",
                            2 => "server full",
                            3 => "device not paired / revoked",
                            4 => "version mismatch",
                            _ => "rate limited",
                        }
                    ),
                    BAD,
                ),
            };
            self.say(m, c);
        }
    }
}

impl Drop for App {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}

fn fingerprint(pk: &[u8; 32]) -> String {
    let h = Sha256::digest(pk);
    h[..8].chunks(2).map(|c| hex::encode(c).to_uppercase()).collect::<Vec<_>>().join("-")
}

fn chip(ui: &mut egui::Ui, text: &str, on: bool) {
    let (bg, fg) = if on { (Color32::from_rgb(46, 125, 50), Color32::WHITE) } else { (Color32::from_rgb(36, 41, 50), Color32::from_gray(120)) };
    egui::Frame::new().fill(bg).corner_radius(8.0).inner_margin(egui::Margin::symmetric(8, 2)).show(ui, |ui| {
        ui.label(RichText::new(text).color(fg).monospace());
    });
}

fn pill(ui: &mut egui::Ui, text: &str, color: Color32) {
    egui::Frame::new().fill(color.gamma_multiply(0.18)).corner_radius(20.0).inner_margin(egui::Margin::symmetric(11, 3)).show(ui, |ui| {
        ui.label(RichText::new(text).color(color).strong());
    });
}

fn card<R>(ui: &mut egui::Ui, edge: Color32, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    // Quiet outline; only a status colour (green, amber, red) tints it.
    let stroke = if edge == Color32::GRAY { LINE } else { edge.gamma_multiply(0.45) };
    egui::Frame::new().fill(CARD).stroke(Stroke::new(1.0_f32, stroke)).corner_radius(14.0).inner_margin(16.0).show(ui, |ui| {
        ui.set_width(ui.available_width());
        add(ui)
    }).inner
}

/// Centre a column of at most `max` width, so wide windows do not stretch cards across the screen.
fn column<R>(ui: &mut egui::Ui, max: f32, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    let avail = ui.available_width();
    let w = avail.min(max);
    let pad = ((avail - w) / 2.0).max(0.0);
    ui.horizontal_top(|ui| {
        ui.add_space(pad);
        ui.vertical(|ui| {
            ui.set_width(w);
            add(ui)
        })
        .inner
    })
    .inner
}

/// A row in the left menu: a rounded highlight, an icon and a label (icon only when the window is narrow).
fn nav_item(ui: &mut egui::Ui, icon: &str, label: &str, selected: bool, compact: bool) -> egui::Response {
    let (r, resp) = ui.allocate_exact_size(egui::vec2(ui.available_width(), 42.0), Sense::click());
    if selected || resp.hovered() {
        ui.painter().rect_filled(r, 12.0, if selected { ACCENT.gamma_multiply(0.18) } else { Color32::from_white_alpha(8) });
    }
    let col = if selected { ACCENT } else { Color32::from_gray(190) };
    if compact {
        ui.painter().text(r.center(), egui::Align2::CENTER_CENTER, icon, egui::FontId::proportional(20.0), col);
        resp.on_hover_text(label)
    } else {
        ui.painter().text(egui::pos2(r.min.x + 16.0, r.center().y), egui::Align2::LEFT_CENTER, icon, egui::FontId::proportional(18.0), col);
        ui.painter().text(egui::pos2(r.min.x + 46.0, r.center().y), egui::Align2::LEFT_CENTER, label, egui::FontId::proportional(15.0), col);
        resp
    }
}

fn held_view(ui: &mut egui::Ui, s: &SessionInfo) {
    let p: &PadState = &s.pad;
    let avail = ui.available_width();
    let wide = avail >= 720.0;
    let pad_w = if wide { (avail * 0.52).clamp(340.0, 460.0) } else { avail.min(460.0) };
    // The drawn gamepad lights up live for whatever this phone is pressing, so every phone can be checked right here.
    let readouts = |ui: &mut egui::Ui| {
        ui.vertical(|ui| {
            let f = |v: i16| v as f32 / 32767.0;
            ui.weak(format!("Left stick   x {:+.2}  y {:+.2}", f(p.lx), f(p.ly)));
            ui.weak(format!("Right stick  x {:+.2}  y {:+.2}", f(p.rx), f(p.ry)));
            ui.weak(format!("Triggers     LT {:>3}  RT {:>3}", p.lt, p.rt));
            ui.add_space(6.0);
            ui.horizontal_wrapped(|ui| {
                ui.weak("Keys");
                if s.keys.is_empty() {
                    ui.weak("none");
                }
                for &k in &s.keys {
                    chip(ui, &hid_name(k), true);
                }
            });
            ui.horizontal_wrapped(|ui| {
                ui.weak("Mouse");
                for (i, n) in ["Left", "Right", "Middle", "X1", "X2"].iter().enumerate() {
                    if s.mouse_buttons >> i & 1 == 1 {
                        chip(ui, n, true);
                    }
                }
                if s.mouse_buttons == 0 {
                    ui.weak("none");
                }
            });
        });
    };
    if wide {
        ui.horizontal_top(|ui| {
            tester::draw_pad(ui, pad_w, p, true);
            ui.add_space(16.0);
            readouts(ui);
        });
    } else {
        tester::draw_pad(ui, pad_w, p, true);
        ui.add_space(6.0);
        readouts(ui);
    }
}

fn draw_qr(ui: &mut egui::Ui, data: &str, size: f32) {
    let Ok(code) = qrcode::QrCode::new(data.as_bytes()) else {
        ui.label("(payload too long for a QR code)");
        return;
    };
    let n = code.width();
    let (r, _) = ui.allocate_exact_size(Vec2::splat(size), Sense::hover());
    let p = ui.painter();
    p.rect_filled(r, 6.0, Color32::WHITE);
    let quiet = 2.0;
    let cell = size / (n as f32 + quiet * 2.0);
    for (i, c) in code.to_colors().iter().enumerate() {
        if *c == qrcode::Color::Dark {
            let (x, y) = ((i % n) as f32, (i / n) as f32);
            let min = r.min + egui::vec2((x + quiet) * cell, (y + quiet) * cell);
            p.rect_filled(egui::Rect::from_min_size(min, Vec2::splat(cell.ceil())), 0.0, Color32::BLACK);
        }
    }
}

fn app_icon() -> egui::IconData {
    // 128x128 RGBA gaming-controller icon, drawn by branding/ (same artwork as the phone app).
    egui::IconData { rgba: include_bytes!("../../assets/icon128.rgba").to_vec(), width: 128, height: 128 }
}

fn style(ctx: &egui::Context) {
    use egui::{FontFamily, FontId, TextStyle};
    ctx.set_visuals(egui::Visuals::dark());
    ctx.style_mut(|s| {
        s.text_styles = [
            (TextStyle::Heading, FontId::new(26.0, FontFamily::Proportional)),
            (TextStyle::Body, FontId::new(15.0, FontFamily::Proportional)),
            (TextStyle::Button, FontId::new(15.0, FontFamily::Proportional)),
            (TextStyle::Small, FontId::new(12.0, FontFamily::Proportional)),
            (TextStyle::Monospace, FontId::new(14.0, FontFamily::Monospace)),
        ]
        .into();
        s.spacing.item_spacing = egui::vec2(10.0, 8.0);
        s.spacing.button_padding = egui::vec2(14.0, 7.0);
        s.spacing.interact_size.y = 32.0;
        s.visuals.panel_fill = BG;
        s.visuals.window_fill = CARD;
        s.visuals.extreme_bg_color = Color32::from_rgb(11, 13, 17);
        s.visuals.faint_bg_color = Color32::from_rgb(20, 24, 30);
        s.visuals.selection.bg_fill = ACCENT.gamma_multiply(0.45);
        s.visuals.hyperlink_color = ACCENT;
        s.visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.0_f32, LINE);
        s.visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, Color32::from_rgb(222, 226, 234));
        s.visuals.widgets.inactive.weak_bg_fill = Color32::from_rgb(32, 38, 48);
        s.visuals.widgets.inactive.bg_fill = Color32::from_rgb(32, 38, 48);
        s.visuals.widgets.inactive.bg_stroke = Stroke::NONE;
        s.visuals.widgets.hovered.weak_bg_fill = Color32::from_rgb(43, 51, 65);
        s.visuals.widgets.hovered.bg_stroke = Stroke::NONE;
        s.visuals.widgets.active.weak_bg_fill = ACCENT.gamma_multiply(0.5);
        for w in [&mut s.visuals.widgets.inactive, &mut s.visuals.widgets.hovered, &mut s.visuals.widgets.active, &mut s.visuals.widgets.noninteractive] {
            w.corner_radius = 10.0.into();
        }
    });
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _f: &mut eframe::Frame) {
        if std::mem::take(&mut self.start_minimized) {
            ctx.send_viewport_cmd(egui::ViewportCommand::Minimized(true));
        }
        self.poll();
        ctx.request_repaint_after(Duration::from_millis(50));
        // Hidden `--shot file.ppm` for documentation/tests: save one frame of the window, then quit.
        if let Some(path) = self.shot.clone() {
            self.frame += 1;
            if self.frame == self.shot_after {
                ctx.send_viewport_cmd(egui::ViewportCommand::Screenshot(egui::UserData::default()));
            }
            let img = ctx.input(|i| i.events.iter().find_map(|e| if let egui::Event::Screenshot { image, .. } = e { Some(image.clone()) } else { None }));
            if let Some(img) = img {
                let mut out = format!("P6\n{} {}\n255\n", img.size[0], img.size[1]).into_bytes();
                for px in &img.pixels {
                    out.extend_from_slice(&[px.r(), px.g(), px.b()]);
                }
                let _ = std::fs::write(path, out);
                ctx.send_viewport_cmd(egui::ViewportCommand::Close);
            }
        }
        let running = self.running();
        let (sessions, now) = {
            let s = self.server.lock().unwrap();
            (s.sessions(), s.elapsed_ms())
        };

        egui::TopBottomPanel::top("top").frame(egui::Frame::new().fill(BAR).stroke(Stroke::new(1.0_f32, LINE)).inner_margin(egui::Margin::symmetric(18, 12))).show(ctx, |ui| {
            ui.horizontal(|ui| {
                let logo = self.logo.get_or_insert_with(|| {
                    let img = egui::ColorImage::from_rgba_unmultiplied([128, 128], include_bytes!("../../assets/icon128.rgba"));
                    ctx.load_texture("ctrlio-logo", img, egui::TextureOptions::LINEAR)
                });
                ui.add(egui::Image::new(&*logo).fit_to_exact_size(egui::vec2(30.0, 30.0)));
                ui.label(RichText::new("Ctrlio").size(22.0).strong());
                ui.add_space(14.0);
                if running {
                    pill(ui, &format!("Running  •  UDP {}", self.settings.port), GOOD);
                    if ui.button("Stop server").clicked() {
                        self.stop_server();
                    }
                } else {
                    pill(ui, "Stopped", BAD);
                    if ui.button("Start server").clicked() {
                        self.start();
                    }
                }
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    let hk = hotkey::label(self.live_hotkey());
                    if ui
                        .add(egui::Button::new(RichText::new("⏹  Release all inputs").color(Color32::WHITE).strong()).fill(Color32::from_rgb(183, 28, 28)))
                        .on_hover_text(format!("Panic button: lifts every key, mouse button and pad button from every device.\nSystem-wide shortcut: {hk}"))
                        .clicked()
                    {
                        self.server.lock().unwrap().release_all();
                        self.say("PANIC: all inputs released".into(), BAD);
                    }
                    ui.weak(hk);
                });
            });
            #[cfg(windows)]
            if let Some(o) = self.conflict.clone() {
                ui.add_space(4.0);
                ui.colored_label(WARN, format!("⚠ Ctrlio is already running ({} · PID {}) and is using port {}.", o.exe, o.pid, self.settings.port));
                ui.horizontal(|ui| {
                    if ui.button("Close it and start here").clicked() {
                        if glp::procs::terminate(o.pid) && glp::procs::wait_free(self.settings.port, 3000) {
                            self.say(format!("closed {} (PID {})", o.exe, o.pid), Color32::GRAY);
                            self.start();
                        } else {
                            self.conflict = None;
                            self.run_error = Some("Could not close the other Ctrlio. Close it yourself, then press Start.".into());
                        }
                    }
                    if ui.button("Keep it, don't start here").clicked() {
                        self.conflict = None;
                    }
                });
            }
            if let Some(e) = &self.run_error {
                ui.add_space(4.0);
                ui.colored_label(BAD, format!("⚠ {e}"));
                ui.label("Another program (or a second copy of this app) may be using the port. Change it in Settings.");
            }
            if let Some(w) = &self.backend_warning {
                ui.add_space(4.0);
                ui.colored_label(WARN, format!("⚠ {w}  Gamepad modes need the ViGEmBus driver; keyboard and mouse still work."));
            }
            if let Some(e) = self.hotkey.error.lock().unwrap().as_ref() {
                ui.add_space(4.0);
                ui.colored_label(WARN, format!("⚠ {e}  The red Release all inputs button still works."));
            }
        });

        // Narrow windows collapse the menu to icons so the content keeps its room.
        let compact = ctx.screen_rect().width() < 860.0;
        egui::SidePanel::left("nav").exact_width(if compact { 72.0 } else { 200.0 }).frame(egui::Frame::new().fill(BAR).stroke(Stroke::new(1.0_f32, LINE)).inner_margin(10.0)).show(ctx, |ui| {
            ui.add_space(6.0);
            let n = sessions.len();
            for (t, icon, label) in [
                (Tab::Devices, "🎮", format!("Devices ({n})")),
                (Tab::Tester, "🕹", "Tester".to_string()),
                (Tab::Pair, "📱", "Pair a phone".to_string()),
                (Tab::Trusted, "🔒", "Trusted".to_string()),
                (Tab::Settings, "⚙", "Settings".to_string()),
            ] {
                if nav_item(ui, icon, &label, self.tab == t, compact).clicked() {
                    self.tab = t;
                }
            }
        });

        egui::CentralPanel::default().frame(egui::Frame::new().fill(BG).inner_margin(egui::Margin::symmetric(22, 18))).show(ctx, |ui| {
            egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
                column(ui, 1040.0, |ui| match self.tab {
                    Tab::Devices => self.devices_tab(ui, &sessions, now),
                    Tab::Tester => self.tester.show(ui, &sessions),
                    Tab::Pair => self.pair_tab(ui, now),
                    Tab::Trusted => self.trusted_tab(ui),
                    Tab::Settings => self.settings_tab(ui),
                });
            });
        });
    }
}

impl App {
    fn devices_tab(&mut self, ui: &mut egui::Ui, sessions: &[SessionInfo], now: u64) {
        ui.heading("Devices");
        ui.add_space(4.0);
        if sessions.is_empty() {
            ui.add_space(24.0);
            ui.vertical_centered(|ui| {
                ui.label(RichText::new("🎮").size(54.0));
                ui.label(RichText::new("No phone connected").size(20.0).strong());
                ui.label("Open the Ctrlio app on a paired phone, or pair a new one.");
                ui.add_space(8.0);
                if ui.add(egui::Button::new(RichText::new("Pair a phone").strong()).fill(ACCENT.gamma_multiply(0.6))).clicked() {
                    self.tab = Tab::Pair;
                }
            });
            return;
        }
        let mut kick = None;
        let mut audio_change: Option<(String, bool)> = None;
        // Where the PC's sound goes: three choices, applied at once.
        let mut mode = if !self.settings.sound_to_phones { 0 } else if self.settings.sound_phones_only { 2 } else { 1 };
        let before = mode;
        ui.horizontal(|ui| {
            ui.label(RichText::new("Sound:").strong());
            ui.radio_value(&mut mode, 0, "PC only").on_hover_text("The PC plays its own sound; no phone gets any.");
            ui.radio_value(&mut mode, 1, "PC + phones").on_hover_text("The PC keeps playing and phones that ask also play it.");
            ui.radio_value(&mut mode, 2, "Phones only").on_hover_text("While a phone is playing the PC's sound, the PC itself is silenced. The PC goes back to normal when no phone is listening, or when Ctrlio closes.");
        });
        if mode != before {
            self.settings.sound_to_phones = mode != 0;
            self.settings.sound_phones_only = mode == 2;
            self.edit.sound_to_phones = self.settings.sound_to_phones;
            self.edit.sound_phones_only = self.settings.sound_phones_only;
            {
                let mut s = self.server.lock().unwrap();
                s.cfg.audio_to_phones = self.settings.sound_to_phones;
                s.cfg.audio_mute_pc = self.settings.sound_phones_only;
            }
            if let Ok(t) = serde_json::to_string_pretty(&self.settings) {
                let _ = std::fs::write(self.data_dir.join("settings.json"), t);
            }
        }
        ui.add_space(4.0);
        ui.vertical(|ui| {
            for s in sessions {
                let age = now.saturating_sub(s.last_rx_ms);
                let (status, color) = if s.muted {
                    ("Panic: ignoring input until the phone lets go", BAD)
                } else if s.released {
                    ("Inputs released (no packets)", WARN)
                } else if age > 250 || s.loss_pct > 20.0 {
                    ("Weak connection", WARN)
                } else {
                    ("Active", GOOD)
                };
                card(ui, color, |ui| {
                    ui.horizontal(|ui| {
                        ui.label(RichText::new(&s.name).strong().size(18.0));
                        pill(ui, status, color);
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui.button("Disconnect").clicked() {
                                kick = Some(s.id);
                            }
                        });
                    });
                    ui.horizontal(|ui| {
                        let mut a = s.allow_audio;
                        if ui.checkbox(&mut a, "Sound").on_hover_text("Let this phone play the PC's audio.").changed() {
                            audio_change = Some((s.pubkey.clone(), a));
                        }
                        if s.audio_streaming {
                            pill(ui, "🔊 playing PC sound", GOOD);
                        } else if s.allow_audio && !self.settings.sound_to_phones {
                            ui.weak("(master switch is off)");
                        }
                    });
                    ui.weak(format!("Pad slot {}   •   {}   •   last packet {age} ms ago   •   loss {:.1}%", s.slot, s.addr.ip(), s.loss_pct));
                    ui.add_space(6.0);
                    held_view(ui, s);
                });
                ui.add_space(8.0);
            }
        });
        if let Some(id) = kick {
            self.server.lock().unwrap().kick(id, "disconnected from the server");
        }
        if let Some((pk, a)) = audio_change {
            self.server.lock().unwrap().set_device_audio(&pk, a);
        }
    }

    fn pair_tab(&mut self, ui: &mut egui::Ui, now: u64) {
        let (pk, info) = {
            let s = self.server.lock().unwrap();
            (s.public_key(), s.pairing_info(now))
        };
        ui.heading("Pair a new phone");
        ui.label("Both devices must be on the same Wi-Fi, hotspot or USB-tethering network.");
        if !self.running() {
            ui.colored_label(WARN, "⚠ The server is stopped. Start it first.");
        }
        ui.add_space(8.0);
        match info {
            None => {
                card(ui, ACCENT, |ui| {
                    ui.label("1.  Press the button below. A code and QR appear for 2 minutes.");
                    ui.label("2.  In the phone app choose “Add PC” and scan the QR (or type the code).");
                    ui.label("3.  Done. The phone is remembered, so next time it connects by itself.");
                    ui.add_space(6.0);
                    if ui.add_enabled(self.running(), egui::Button::new(RichText::new("Start pairing").strong()).fill(ACCENT.gamma_multiply(0.6))).clicked() {
                        let code = self.server.lock().unwrap().start_pairing(now);
                        self.say(format!("pairing window opened (code {code})"), ACCENT);
                    }
                });
            }
            Some((code, left)) => {
                if self.ips.is_empty() {
                    self.ips = list_ips();
                }
                let (name, port) = {
                    let s = self.server.lock().unwrap();
                    (s.cfg.name.clone(), s.cfg.port)
                };
                let ip = self.ips.get(self.ip_choice).map(|x| x.1.clone()).unwrap_or_else(|| "0.0.0.0".into());
                let url = format!("glp://{ip}:{port}?pk={}&code={code}&name={}", hex::encode(pk), name.replace(' ', "_"));
                card(ui, ACCENT, |ui| {
                    ui.horizontal_wrapped(|ui| {
                        ui.vertical(|ui| {
                            draw_qr(ui, &url, 236.0);
                            ui.add_space(2.0);
                            ui.label(RichText::new("Scan with the Ctrlio app").small().weak());
                        });
                        ui.add_space(20.0);
                        ui.vertical(|ui| {
                            ui.label("Or type this code in the app");
                            ui.label(RichText::new(format!("{} {}", &code[..3], &code[3..])).size(46.0).monospace().strong().color(ACCENT));
                            ui.horizontal(|ui| {
                                pill(ui, &format!("expires in {} s", left / 1000), if left < 20_000 { WARN } else { GOOD });
                                ui.weak("one use");
                            });
                            ui.add_space(8.0);
                            ui.label("Server address");
                            egui::ComboBox::from_id_salt("ip").width(270.0).selected_text(self.ips.get(self.ip_choice).map(|x| x.0.clone()).unwrap_or_else(|| "No network found".into())).show_ui(ui, |ui| {
                                for (i, (l, _)) in self.ips.iter().enumerate() {
                                    ui.selectable_value(&mut self.ip_choice, i, l);
                                }
                            });
                            ui.weak(format!("Port {port}"));
                            ui.add_space(8.0);
                            ui.label("If you typed the code, the phone must show this fingerprint:");
                            ui.label(RichText::new(fingerprint(&pk)).monospace().strong().size(17.0));
                            ui.add_space(8.0);
                            if ui.button("Cancel pairing").clicked() {
                                self.server.lock().unwrap().stop_pairing();
                            }
                        });
                    });
                });
            }
        }
        ui.add_space(12.0);
        ui.collapsing("Phone can't find the PC? (Windows Firewall)", |ui| {
            ui.label("Allow the port through the firewall once. Run this in an Administrator PowerShell:");
            let cmd = format!("netsh advfirewall firewall add rule name=\"Ctrlio\" dir=in action=allow protocol=UDP localport={}", self.settings.port);
            ui.label(RichText::new(&cmd).monospace());
            ui.horizontal(|ui| {
                if ui.button("Copy command").clicked() {
                    ui.ctx().copy_text(cmd);
                    self.copied = Some(Instant::now());
                }
                if self.copied.map_or(false, |t| t.elapsed() < Duration::from_secs(2)) {
                    ui.colored_label(GOOD, "Copied");
                }
            });
        });
    }

    fn trusted_tab(&mut self, ui: &mut egui::Ui) {
        ui.heading("Trusted devices");
        ui.label("Paired phones can connect without a code. Revoking disconnects the phone immediately.");
        ui.add_space(8.0);
        let devices = self.server.lock().unwrap().store.devices.clone();
        if devices.is_empty() {
            card(ui, Color32::GRAY, |ui| {
                ui.weak("No paired devices yet. Use “Pair a phone” to add one.");
            });
        }
        let mut revoke = None;
        let mut text_change = None;
        let mut audio_change: Option<(String, bool)> = None;
        for d in &devices {
            card(ui, Color32::GRAY, |ui| {
                ui.horizontal(|ui| {
                    ui.label(RichText::new(&d.name).strong().size(16.0));
                    ui.weak(format!("key {}…", &d.pubkey[..12]));
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        let armed = self.revoke_armed.as_deref() == Some(&d.pubkey);
                        let btn = if armed { egui::Button::new(RichText::new("Click again to confirm").color(Color32::WHITE)).fill(Color32::from_rgb(183, 28, 28)) } else { egui::Button::new("Revoke") };
                        if ui.add(btn).clicked() {
                            if armed {
                                revoke = Some(d.pubkey.clone());
                            } else {
                                self.revoke_armed = Some(d.pubkey.clone());
                            }
                        }
                        let mut allow = d.allow_text;
                        if ui.checkbox(&mut allow, "Allow typing text on this PC").on_hover_text("Lets this phone's keyboard type text. Off by default for safety.").changed() {
                            text_change = Some((d.pubkey.clone(), allow));
                        }
                        let mut snd = d.allow_audio;
                        if ui.checkbox(&mut snd, "Allow PC sound").on_hover_text("Lets this phone play the PC's audio.").changed() {
                            audio_change = Some((d.pubkey.clone(), snd));
                        }
                    });
                });
            });
            ui.add_space(6.0);
        }
        if let Some(pk) = revoke {
            self.server.lock().unwrap().revoke_device(&pk);
            self.revoke_armed = None;
            self.say("device revoked".into(), WARN);
        }
        if let Some((pk, a)) = text_change {
            self.server.lock().unwrap().set_device_text(&pk, a);
        }
        if let Some((pk, a)) = audio_change {
            self.server.lock().unwrap().set_device_audio(&pk, a);
        }
    }

    fn settings_tab(&mut self, ui: &mut egui::Ui) {
        ui.heading("Settings");
        ui.add_space(6.0);
        let e = &mut self.edit;
        card(ui, Color32::GRAY, |ui| {
            egui::Grid::new("settings").num_columns(2).spacing([24.0, 10.0]).show(ui, |ui| {
                ui.label("Server name");
                ui.add(egui::TextEdit::singleline(&mut e.name).desired_width(220.0));
                ui.end_row();
                ui.label("UDP port");
                let mut p = e.port as u32;
                ui.add(egui::DragValue::new(&mut p).range(1024..=65535));
                e.port = p as u16;
                ui.end_row();
                ui.label("Max phones").on_hover_text("Windows games can see 4 gamepads. Phones 5 and up can still connect and use the keyboard and mouse.");
                ui.add(egui::DragValue::new(&mut e.max_devices).range(1..=16));
                ui.end_row();
                ui.label("Watchdog").on_hover_text("No packets for this long => all of that phone's inputs are released");
                ui.add(egui::Slider::new(&mut e.watchdog_ms, 200..=2000).suffix(" ms"));
                ui.end_row();
                ui.label("Disconnect after");
                ui.add(egui::Slider::new(&mut e.dead_ms, 1000..=30000).suffix(" ms"));
                ui.end_row();
                ui.label("Panic shortcut").on_hover_text("Works system-wide, even while a game has focus");
                egui::ComboBox::from_id_salt("hk").selected_text(hotkey::label(e.panic_hotkey_vk)).show_ui(ui, |ui| {
                    for (l, vk) in hotkey::CHOICES {
                        ui.selectable_value(&mut e.panic_hotkey_vk, vk, l);
                    }
                });
                ui.end_row();
                ui.label("Start server when the app opens");
                ui.checkbox(&mut e.start_server_on_launch, "");
                ui.end_row();
            });
        });
        e.name.truncate(32);
        if e.dead_ms <= e.watchdog_ms {
            e.dead_ms = e.watchdog_ms + 500;
        }
        ui.add_space(8.0);
        let changed = self.edit != self.settings;
        ui.horizontal(|ui| {
            if ui.add_enabled(changed, egui::Button::new(RichText::new("Apply").strong()).fill(if changed { ACCENT.gamma_multiply(0.6) } else { Color32::from_gray(45) })).clicked() {
                self.apply_settings();
            }
            if ui.add_enabled(changed, egui::Button::new("Revert")).clicked() {
                self.edit = self.settings.clone();
            }
            if changed {
                ui.weak("Changing the port restarts the server and disconnects phones.");
            }
        });
        ui.add_space(10.0);
        card(ui, Color32::GRAY, |ui| {
            let mut a = self.autostart;
            if ui.checkbox(&mut a, "Start Ctrlio with Windows (minimized)").changed() {
                if set_autostart(a) {
                    self.autostart = a;
                } else {
                    self.autostart = autostart_enabled();
                }
            }
            ui.add_space(4.0);
            ui.horizontal(|ui| {
                ui.weak("Data folder");
                ui.label(RichText::new(self.data_dir.display().to_string()).monospace());
                if ui.small_button("Open").clicked() {
                    let _ = std::process::Command::new("explorer").arg(&self.data_dir).spawn();
                }
            });
        });
    }
}

fn main() -> eframe::Result {
    let args: Vec<String> = std::env::args().collect();
    let tab = args.iter().position(|a| a == "--tab").and_then(|i| args.get(i + 1)).and_then(|t| {
        Some(match t.as_str() {
            "devices" => Tab::Devices,
            "tester" => Tab::Tester,
            "pair" => Tab::Pair,
            "trusted" => Tab::Trusted,
            "settings" => Tab::Settings,
            _ => return None,
        })
    });
    let pair = args.iter().any(|a| a == "--pair");
    let minimized = args.iter().any(|a| a == "--minimized");
    let shot = args.iter().position(|a| a == "--shot").and_then(|i| args.get(i + 1)).cloned();
    let demo = args.iter().any(|a| a == "--demo");
    // Hidden `--size 900x600` for screenshots of other window sizes.
    let size = args.iter().position(|a| a == "--size").and_then(|i| args.get(i + 1)).and_then(|v| v.split_once('x')).and_then(|(w, h)| Some([w.parse::<f32>().ok()?, h.parse::<f32>().ok()?])).unwrap_or([1040.0, 700.0]);
    let opts = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_inner_size(size)
            .with_min_inner_size([560.0, 480.0])
            .with_title("Ctrlio")
            .with_icon(Arc::new(app_icon())),
        ..Default::default()
    };
    eframe::run_native(
        "Ctrlio",
        opts,
        Box::new(move |cc| {
            style(&cc.egui_ctx);
            let mut a = App::new(tab, pair);
            a.start_minimized = minimized;
            a.shot = shot.clone();
            a.shot_after = args.iter().position(|x| x == "--shot-after").and_then(|i| args.get(i + 1)).and_then(|v| v.parse().ok()).unwrap_or(30);
            a.tester.demo = demo;
            Ok(Box::new(a))
        }),
    )
}
