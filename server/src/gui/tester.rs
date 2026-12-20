//! Gamepad tester: a drawn Xbox-style pad that lights up live, plus a checklist of every input.
//! Two sources: what the server received from a phone, or what Windows itself reports through XInput
//! (the same view a game gets, so it also proves the virtual-pad driver path works).
use eframe::egui::{self, Align2, Color32, FontId, Pos2, Rect, RichText, Sense, Shape, Stroke, Vec2};
use glp::backend::PadState;
use glp::server::SessionInfo;
use std::collections::VecDeque;
use std::time::Instant;

const GOOD: Color32 = Color32::from_rgb(102, 187, 106);
const ACCENT: Color32 = Color32::from_rgb(108, 140, 255);
const WARN: Color32 = Color32::from_rgb(255, 202, 40);
const CARD: Color32 = Color32::from_rgb(23, 27, 34);
const IDLE: Color32 = Color32::from_rgb(78, 86, 100);

/// (mask, name) in the XInput bit layout. Index = position in the checklist.
const BUTTONS: [(u16, &str); 15] = [
    (1 << 12, "A"),
    (1 << 13, "B"),
    (1 << 14, "X"),
    (1 << 15, "Y"),
    (1 << 8, "LB"),
    (1 << 9, "RB"),
    (1 << 5, "Back"),
    (1 << 4, "Start"),
    (1 << 10, "Guide"),
    (1 << 6, "L3 (stick press)"),
    (1 << 7, "R3 (stick press)"),
    (1 << 0, "D-pad up"),
    (1 << 1, "D-pad down"),
    (1 << 2, "D-pad left"),
    (1 << 3, "D-pad right"),
];

#[derive(PartialEq, Clone, Copy)]
enum Source {
    Phone,
    Windows,
}

#[derive(Default, Clone)]
struct StickStats {
    /// Furthest reach (0..1) to the left, right, up, down.
    reach: [f32; 4],
    max_mag: f32,
    trail: VecDeque<(f32, f32)>,
}

impl StickStats {
    fn feed(&mut self, x: i16, y: i16) {
        let (fx, fy) = (x as f32 / 32767.0, y as f32 / 32767.0);
        self.reach[0] = self.reach[0].max(-fx);
        self.reach[1] = self.reach[1].max(fx);
        self.reach[2] = self.reach[2].max(fy);
        self.reach[3] = self.reach[3].max(-fy);
        self.max_mag = self.max_mag.max((fx * fx + fy * fy).sqrt());
        if fx.abs() > 0.02 || fy.abs() > 0.02 || !self.trail.is_empty() {
            self.trail.push_back((fx, fy));
            while self.trail.len() > 90 {
                self.trail.pop_front();
            }
        }
    }
    fn done(&self) -> bool {
        self.reach.iter().all(|r| *r >= 0.9)
    }
}

pub struct Tester {
    /// Hidden `--demo` flag: feed a fixed fake pad state (used to screenshot the drawing).
    pub demo: bool,
    source: Source,
    phone_id: Option<u32>,
    win_slot: u32,
    t0: Instant,
    counts: [u32; 15],
    seen: [bool; 15],
    down_at: [Option<f64>; 15],
    lt_max: u8,
    rt_max: u8,
    ls: StickStats,
    rs: StickStats,
    prev: PadState,
    log: VecDeque<(f64, String)>,
    updates: VecDeque<Instant>,
    xin_connected: [bool; 4],
    last_xin_packet: u32,
}

impl Default for Tester {
    fn default() -> Self {
        Tester {
            demo: false,
            source: Source::Phone,
            phone_id: None,
            win_slot: 0,
            t0: Instant::now(),
            counts: [0; 15],
            seen: [false; 15],
            down_at: [None; 15],
            lt_max: 0,
            rt_max: 0,
            ls: StickStats::default(),
            rs: StickStats::default(),
            prev: PadState::default(),
            log: VecDeque::new(),
            updates: VecDeque::new(),
            xin_connected: [false; 4],
            last_xin_packet: 0,
        }
    }
}

#[cfg(windows)]
fn xinput(slot: u32) -> Option<(PadState, u32)> {
    use windows::Win32::UI::Input::XboxController::{XInputGetState, XINPUT_STATE};
    let mut st = XINPUT_STATE::default();
    // SAFETY: plain FFI call with a valid out pointer.
    if unsafe { XInputGetState(slot, &mut st) } != 0 {
        return None;
    }
    let g = st.Gamepad;
    Some((
        PadState { buttons: g.wButtons.0, lt: g.bLeftTrigger, rt: g.bRightTrigger, lx: g.sThumbLX, ly: g.sThumbLY, rx: g.sThumbRX, ry: g.sThumbRY },
        st.dwPacketNumber,
    ))
}
#[cfg(not(windows))]
fn xinput(_slot: u32) -> Option<(PadState, u32)> {
    None
}

impl Tester {
    fn reset(&mut self) {
        let demo = self.demo;
        let (source, phone_id, win_slot) = (self.source, self.phone_id, self.win_slot);
        *self = Tester::default();
        self.demo = demo;
        self.source = source;
        self.phone_id = phone_id;
        self.win_slot = win_slot;
    }

    fn now(&self) -> f64 {
        self.t0.elapsed().as_secs_f64()
    }

    fn push_log(&mut self, s: String) {
        let t = self.now();
        self.log.push_back((t, s));
        while self.log.len() > 10 {
            self.log.pop_front();
        }
    }

    fn feed(&mut self, p: PadState) {
        let t = self.now();
        if p != self.prev {
            self.updates.push_back(Instant::now());
        }
        while self.updates.front().map_or(false, |u| u.elapsed().as_secs_f32() > 1.0) {
            self.updates.pop_front();
        }
        for (i, (mask, name)) in BUTTONS.iter().enumerate() {
            let (was, is) = (self.prev.buttons & mask != 0, p.buttons & mask != 0);
            if is && !was {
                self.counts[i] += 1;
                self.seen[i] = true;
                self.down_at[i] = Some(t);
                self.push_log(format!("{name} pressed"));
            } else if was && !is {
                let held = self.down_at[i].take().map_or(0.0, |d| t - d);
                self.push_log(format!("{name} released  (held {held:.2} s)"));
            }
        }
        self.lt_max = self.lt_max.max(p.lt);
        self.rt_max = self.rt_max.max(p.rt);
        self.ls.feed(p.lx, p.ly);
        self.rs.feed(p.rx, p.ry);
        if self.ls.trail.back().is_some() && p.lx == 0 && p.ly == 0 && self.prev.lx == 0 && self.prev.ly == 0 {
            self.ls.trail.pop_front();
        }
        if self.rs.trail.back().is_some() && p.rx == 0 && p.ry == 0 && self.prev.rx == 0 && self.prev.ry == 0 {
            self.rs.trail.pop_front();
        }
        self.prev = p;
    }

    fn tested_count(&self) -> (usize, usize) {
        let mut n = self.seen.iter().filter(|s| **s).count();
        let mut total = BUTTONS.len();
        total += 4; // LT, RT, left stick, right stick
        n += (self.lt_max >= 250) as usize + (self.rt_max >= 250) as usize + self.ls.done() as usize + self.rs.done() as usize;
        (n, total)
    }

    pub fn show(&mut self, ui: &mut egui::Ui, sessions: &[SessionInfo]) {
        ui.heading("Gamepad tester");
        ui.add_space(2.0);
        ui.weak("Press every button and move every stick. Each input is ticked off once it has been seen.");
        ui.add_space(6.0);

        // ---- source ----
        for s in 0..4u32 {
            self.xin_connected[s as usize] = xinput(s).is_some();
        }
        ui.horizontal_wrapped(|ui| {
            ui.selectable_value(&mut self.source, Source::Phone, "From a phone");
            ui.selectable_value(&mut self.source, Source::Windows, "From Windows (what games see)");
            ui.add_space(10.0);
            match self.source {
                Source::Phone => {
                    if sessions.is_empty() {
                        ui.colored_label(WARN, "No phone connected.");
                    } else {
                        if self.phone_id.map_or(true, |id| !sessions.iter().any(|s| s.id == id)) {
                            self.phone_id = sessions.first().map(|s| s.id);
                        }
                        let cur = sessions.iter().find(|s| Some(s.id) == self.phone_id).map_or("?".to_string(), |s| s.name.clone());
                        egui::ComboBox::from_id_salt("tester_phone").selected_text(cur).show_ui(ui, |ui| {
                            for s in sessions {
                                ui.selectable_value(&mut self.phone_id, Some(s.id), &s.name);
                            }
                        });
                    }
                }
                Source::Windows => {
                    let label = |i: u32, c: bool| format!("Controller {}  {}", i + 1, if c { "● connected" } else { "○ empty" });
                    egui::ComboBox::from_id_salt("tester_slot").selected_text(label(self.win_slot, self.xin_connected[self.win_slot as usize])).show_ui(ui, |ui| {
                        for i in 0..4u32 {
                            ui.selectable_value(&mut self.win_slot, i, label(i, self.xin_connected[i as usize]));
                        }
                    });
                    if !self.xin_connected[self.win_slot as usize] {
                        ui.colored_label(WARN, "Nothing on this slot. Connect a phone in a gamepad layout, or try another slot.");
                    }
                }
            }
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                if ui.button("Reset test").clicked() {
                    self.reset();
                }
            });
        });
        ui.add_space(6.0);

        // ---- read the pad ----
        let pad: Option<PadState> = if self.demo {
            Some(PadState { buttons: (1 << 12) | (1 << 9) | (1 << 3) | (1 << 6), lt: 180, rt: 40, lx: 14000, ly: -22000, rx: -30000, ry: 9000 })
        } else { match self.source {
            Source::Phone => sessions.iter().find(|s| Some(s.id) == self.phone_id).map(|s| s.pad),
            Source::Windows => xinput(self.win_slot).map(|(p, n)| {
                self.last_xin_packet = n;
                p
            }),
        } };
        if let Some(p) = pad {
            self.feed(p);
        }
        let live = pad.unwrap_or_default();

        let total_w = ui.available_width();
        let wide = total_w >= 780.0;
        let pad_w = if wide { (total_w * 0.5).clamp(340.0, 600.0) } else { total_w.min(600.0) };
        let side_w = if wide { total_w - pad_w - 16.0 } else { total_w };
        let this = &*self;

        // ---------------- the drawn pad, progress and press log ----------------
        let left = |ui: &mut egui::Ui| {
            ui.vertical(|ui| {
                ui.set_width(pad_w);
                draw_pad(ui, pad_w, &live, pad.is_some());
                ui.add_space(6.0);
                let (n, total) = this.tested_count();
                ui.horizontal(|ui| {
                    ui.add(egui::ProgressBar::new(n as f32 / total as f32).desired_width((pad_w - 170.0).max(120.0)).fill(if n == total { GOOD } else { ACCENT }));
                    ui.label(RichText::new(if n == total { "All inputs OK ✔".to_string() } else { format!("{n} of {total} tested") }).strong());
                });
                ui.add_space(6.0);
                panel(ui, pad_w, |ui| {
                    ui.horizontal(|ui| {
                        ui.label(RichText::new("Recent presses").strong());
                        ui.weak(format!("{} updates/s", this.updates.len()));
                    });
                    if this.log.is_empty() {
                        ui.weak("Nothing yet.");
                    }
                    for (t, m) in this.log.iter().rev() {
                        ui.label(RichText::new(format!("{:>6.1}s   {m}", t)).monospace().color(Color32::from_gray(190)));
                    }
                });
            });
        };

        // ---------------- checklist and readouts ----------------
        let right = |ui: &mut egui::Ui| {
            ui.vertical(|ui| {
                ui.set_width(side_w);
                panel(ui, side_w, |ui| {
                    ui.label(RichText::new("Buttons").strong());
                    egui::Grid::new("tester_buttons").num_columns(4).spacing([14.0, 3.0]).show(ui, |ui| {
                        for (i, (mask, name)) in BUTTONS.iter().enumerate() {
                            let down = live.buttons & mask != 0;
                            let col = if down { GOOD } else if this.seen[i] { GOOD.gamma_multiply(0.55) } else { IDLE };
                            ui.label(RichText::new(if this.seen[i] { "✔" } else { "○" }).color(col));
                            ui.label(RichText::new(*name).color(if down { Color32::WHITE } else { Color32::from_gray(200) }).strong());
                            ui.label(RichText::new(if down { "DOWN" } else { "" }).color(GOOD).monospace());
                            ui.weak(format!("×{}", this.counts[i]));
                            ui.end_row();
                        }
                    });
                });
                ui.add_space(8.0);
                panel(ui, side_w, |ui| {
                    ui.label(RichText::new("Triggers").strong());
                    trigger_row(ui, "LT", live.lt, this.lt_max);
                    trigger_row(ui, "RT", live.rt, this.rt_max);
                });
                ui.add_space(8.0);
                panel(ui, side_w, |ui| {
                    ui.label(RichText::new("Sticks").strong());
                    ui.weak("Push each stick all the way left, right, up and down.");
                    ui.horizontal_wrapped(|ui| {
                        stick_panel(ui, "Left", live.lx, live.ly, &this.ls);
                        ui.add_space(10.0);
                        stick_panel(ui, "Right", live.rx, live.ry, &this.rs);
                    });
                });
                ui.add_space(8.0);
                ui.weak(format!(
                    "Raw buttons 0x{:04X}   LT {}  RT {}   {}",
                    live.buttons,
                    live.lt,
                    live.rt,
                    if this.source == Source::Windows { format!("XInput packet {}", this.last_xin_packet) } else { String::new() }
                ));
                if this.source == Source::Windows {
                    ui.weak("Guide is not reported by Windows XInput, so it can only be tested from a phone.");
                }
            });
        };

        if wide {
            ui.horizontal_top(|ui| {
                left(ui);
                ui.add_space(16.0);
                right(ui);
            });
        } else {
            left(ui);
            ui.add_space(10.0);
            right(ui);
        }
        ui.ctx().request_repaint_after(std::time::Duration::from_millis(16));
    }
}

fn trigger_row(ui: &mut egui::Ui, name: &str, v: u8, max: u8) {
    ui.horizontal(|ui| {
        ui.label(RichText::new(if max >= 250 { "✔" } else { "○" }).color(if max >= 250 { GOOD } else { IDLE }));
        ui.label(RichText::new(name).strong());
        ui.add(egui::ProgressBar::new(v as f32 / 255.0).desired_width(170.0).fill(ACCENT).text(format!("{v}")));
        ui.weak(format!("max {max}"));
    });
}

fn stick_panel(ui: &mut egui::Ui, name: &str, x: i16, y: i16, st: &StickStats) {
    ui.vertical(|ui| {
        ui.horizontal(|ui| {
            ui.label(RichText::new(if st.done() { "✔" } else { "○" }).color(if st.done() { GOOD } else { IDLE }));
            ui.label(RichText::new(name).strong());
        });
        let (r, _) = ui.allocate_exact_size(Vec2::splat(120.0), Sense::hover());
        let p = ui.painter_at(r);
        let c = r.center();
        let rad = 56.0;
        p.circle_filled(c, rad, Color32::from_rgb(22, 25, 29));
        p.circle_stroke(c, rad, Stroke::new(1.5_f32, Color32::from_gray(110)));
        p.circle_stroke(c, rad * 0.9, Stroke::new(0.7_f32, Color32::from_gray(60)));
        p.line_segment([c - Vec2::new(rad, 0.0), c + Vec2::new(rad, 0.0)], Stroke::new(0.5_f32, Color32::from_gray(70)));
        p.line_segment([c - Vec2::new(0.0, rad), c + Vec2::new(0.0, rad)], Stroke::new(0.5_f32, Color32::from_gray(70)));
        let pts: Vec<Pos2> = st.trail.iter().map(|(fx, fy)| c + Vec2::new(*fx, -*fy) * rad).collect();
        if pts.len() > 1 {
            p.add(Shape::line(pts, Stroke::new(1.2_f32, ACCENT.gamma_multiply(0.6))));
        }
        let d = Vec2::new(x as f32 / 32767.0, -(y as f32) / 32767.0) * rad;
        p.circle_filled(c + d, 6.0, GOOD);
        ui.weak(format!("x {:+.2}   y {:+.2}", x as f32 / 32767.0, y as f32 / 32767.0));
        ui.horizontal(|ui| {
            for (i, n) in ["◀", "▶", "▲", "▼"].iter().enumerate() {
                ui.label(RichText::new(*n).color(if st.reach[i] >= 0.9 { GOOD } else { IDLE }));
            }
            ui.weak(format!("max {:.0}%", st.max_mag.min(1.0) * 100.0));
        });
    });
}

/// Points of a stadium (capsule) from `a` to `b` with radius `r`: a convex polygon, so egui fills it exactly.
fn capsule(a: Pos2, b: Pos2, r: f32) -> Vec<Pos2> {
    let th = (b.y - a.y).atan2(b.x - a.x);
    let mut v = Vec::with_capacity(34);
    for i in 0..=16 {
        let t = th - std::f32::consts::FRAC_PI_2 + std::f32::consts::PI * i as f32 / 16.0;
        v.push(b + Vec2::angled(t) * r);
    }
    for i in 0..=16 {
        let t = th + std::f32::consts::FRAC_PI_2 + std::f32::consts::PI * i as f32 / 16.0;
        v.push(a + Vec2::angled(t) * r);
    }
    v
}

/// Points of a rounded rectangle (convex).
fn rrect(r: Rect, rad: f32) -> Vec<Pos2> {
    let rad = rad.min(r.width() / 2.0).min(r.height() / 2.0);
    let mut v = Vec::new();
    for (cx, cy, a0) in [(r.max.x - rad, r.min.y + rad, -90.0f32), (r.max.x - rad, r.max.y - rad, 0.0), (r.min.x + rad, r.max.y - rad, 90.0), (r.min.x + rad, r.min.y + rad, 180.0)] {
        for i in 0..=8 {
            v.push(Pos2::new(cx, cy) + Vec2::angled((a0 + 90.0 * i as f32 / 8.0).to_radians()) * rad);
        }
    }
    v
}

/// The pad drawing, in a 100 x 67.5 design space scaled to the allocated width. Parts light up while pressed.
pub fn draw_pad(ui: &mut egui::Ui, w: f32, p: &PadState, live: bool) {
    let (r, _) = ui.allocate_exact_size(Vec2::new(w, w * 0.675), Sense::hover());
    let painter = ui.painter_at(r);
    let s = r.width() / 100.0;
    let pt = |x: f32, y: f32| r.min + Vec2::new(x, y) * s;
    let on = |mask: u16| p.buttons & mask != 0;
    let dim = |c: Color32| if live { c } else { c.gamma_multiply(0.55) };
    let text = |pos: Pos2, t: &str, size: f32, col: Color32| {
        painter.text(pos, Align2::CENTER_CENTER, t, FontId::proportional(size * s), col);
    };

    // ---- body: centre block plus two angled grips. Outline first (slightly larger), then the fill, so the edge is one clean line.
    let pieces = |grow: f32| -> Vec<Vec<Pos2>> {
        vec![
            rrect(Rect::from_min_max(pt(11.0 - grow, 11.0 - grow), pt(89.0 + grow, 44.0 + grow)), (12.0 + grow) * s),
            capsule(pt(20.0, 32.0), pt(12.0, 53.0), (11.0 + grow) * s),
            capsule(pt(80.0, 32.0), pt(88.0, 53.0), (11.0 + grow) * s),
        ]
    };
    let edge = dim(Color32::from_rgb(104, 115, 133));
    let fill = dim(Color32::from_rgb(62, 70, 84));
    for poly in pieces(0.9) {
        painter.add(Shape::convex_polygon(poly.into_iter().map(|q| q).collect(), edge, Stroke::NONE));
    }
    for poly in pieces(0.0) {
        painter.add(Shape::convex_polygon(poly, fill, Stroke::NONE));
    }
    // ---- shoulder: trigger gauge on top, bumper under it
    for (x0, tv, name, bmask) in [(14.0f32, p.lt, "LT", 1u16 << 8), (66.0, p.rt, "RT", 1 << 9)] {
        let rect = Rect::from_min_max(pt(x0, 0.6), pt(x0 + 20.0, 5.6));
        painter.add(Shape::convex_polygon(rrect(rect, 2.5 * s), Color32::from_rgb(25, 28, 33), Stroke::new(1.0_f32, Color32::from_gray(70))));
        let f = tv as f32 / 255.0;
        if f > 0.0 {
            let fr = Rect::from_min_max(rect.min, Pos2::new(rect.min.x + rect.width() * f, rect.max.y));
            painter.add(Shape::convex_polygon(rrect(fr, 2.5 * s), ACCENT, Stroke::NONE));
        }
        text(rect.center(), &format!("{name}  {tv}"), 2.8, Color32::WHITE);
        let b = Rect::from_min_max(pt(x0, 7.0), pt(x0 + 20.0, 12.4));
        let down = on(bmask);
        painter.add(Shape::convex_polygon(rrect(b, 2.6 * s), if down { GOOD } else { dim(Color32::from_rgb(62, 69, 82)) }, Stroke::new(1.0_f32, Color32::from_gray(25))));
        text(b.center(), if bmask == 1 << 8 { "LB" } else { "RB" }, 3.0, if down { Color32::BLACK } else { Color32::from_gray(200) });
    }

    // ---- sticks: dark well, ring, cap that follows the stick
    let stick = |cx: f32, cy: f32, x: i16, y: i16, click: bool| {
        let c = pt(cx, cy);
        painter.circle_filled(c, 9.4 * s, Color32::from_rgb(28, 31, 38));
        painter.circle_stroke(c, 9.4 * s, Stroke::new(1.2_f32, Color32::from_gray(80)));
        let d = Vec2::new(x as f32 / 32767.0, -(y as f32) / 32767.0) * 3.6 * s;
        let cap = if click { GOOD } else if x != 0 || y != 0 { ACCENT } else { dim(Color32::from_rgb(78, 86, 100)) };
        painter.circle_filled(c + d, 6.4 * s, cap);
        painter.circle_stroke(c + d, 6.4 * s, Stroke::new(1.0_f32, Color32::from_black_alpha(120)));
        painter.circle_stroke(c + d, 3.6 * s, Stroke::new(0.8_f32, Color32::from_white_alpha(70)));
    };
    stick(27.0, 24.0, p.lx, p.ly, on(1 << 6));
    stick(61.0, 39.0, p.rx, p.ry, on(1 << 7));

    // ---- d-pad: round plate with a cross and four arrows
    let dc = pt(39.0, 39.0);
    painter.circle_filled(dc, 8.6 * s, Color32::from_rgb(33, 37, 45));
    painter.circle_stroke(dc, 8.6 * s, Stroke::new(1.0_f32, Color32::from_gray(70)));
    for (mask, dx, dy) in [(1u16 << 0, 0.0f32, -1.0f32), (1 << 1, 0.0, 1.0), (1 << 2, -1.0, 0.0), (1 << 3, 1.0, 0.0)] {
        let c = dc + Vec2::new(dx, dy) * 4.6 * s;
        let size = if dx == 0.0 { Vec2::new(4.6, 5.6) } else { Vec2::new(5.6, 4.6) };
        let down = on(mask);
        painter.add(Shape::convex_polygon(rrect(Rect::from_center_size(c, size * s), 1.1 * s), if down { GOOD } else { dim(Color32::from_rgb(86, 95, 110)) }, Stroke::NONE));
        let tip = c + Vec2::new(dx, dy) * 1.2 * s;
        let (px, py) = (-dy, dx);
        painter.add(Shape::convex_polygon(
            vec![tip + Vec2::new(dx, dy) * 0.9 * s, tip - Vec2::new(dx, dy) * 0.7 * s + Vec2::new(px, py) * 1.2 * s, tip - Vec2::new(dx, dy) * 0.7 * s - Vec2::new(px, py) * 1.2 * s],
            if down { Color32::BLACK } else { Color32::from_black_alpha(130) },
            Stroke::NONE,
        ));
    }
    painter.rect_filled(Rect::from_center_size(dc, Vec2::splat(4.8) * s), 0.0, dim(Color32::from_rgb(86, 95, 110)));

    // ---- face buttons on a dark plate
    let fc = pt(76.0, 25.0);
    painter.circle_filled(fc, 11.4 * s, Color32::from_rgb(33, 37, 45));
    painter.circle_stroke(fc, 11.4 * s, Stroke::new(1.0_f32, Color32::from_gray(70)));
    let face = |cx: f32, cy: f32, mask: u16, name: &str, col: Color32| {
        let c = pt(cx, cy);
        let down = on(mask);
        if down {
            painter.circle_filled(c, 5.6 * s, col.gamma_multiply(0.35)); // glow
        }
        painter.circle_filled(c, 4.2 * s, if down { col } else { dim(Color32::from_rgb(36, 40, 48)) });
        painter.circle_stroke(c, 4.2 * s, Stroke::new(1.3_f32, dim(col)));
        text(c, name, 4.3, if down { Color32::BLACK } else { dim(col) });
    };
    face(76.0, 18.4, 1 << 15, "Y", Color32::from_rgb(255, 202, 40));
    face(69.4, 25.0, 1 << 14, "X", Color32::from_rgb(66, 165, 245));
    face(82.6, 25.0, 1 << 13, "B", Color32::from_rgb(239, 83, 80));
    face(76.0, 31.6, 1 << 12, "A", Color32::from_rgb(102, 187, 106));

    // ---- centre: guide, back (two squares), start (menu lines)
    let g = pt(50.0, 17.5);
    let gd = on(1 << 10);
    if gd {
        painter.circle_filled(g, 4.8 * s, GOOD.gamma_multiply(0.35));
    }
    painter.circle_filled(g, 3.4 * s, if gd { GOOD } else { dim(Color32::from_rgb(70, 78, 92)) });
    painter.circle_stroke(g, 3.4 * s, Stroke::new(0.9_f32, Color32::from_gray(25)));
    let gi = if gd { Color32::BLACK } else { Color32::from_gray(190) };
    painter.line_segment([g + Vec2::new(-1.2, -1.2) * s, g + Vec2::new(1.2, 1.2) * s], Stroke::new(0.8_f32, gi));
    painter.line_segment([g + Vec2::new(-1.2, 1.2) * s, g + Vec2::new(1.2, -1.2) * s], Stroke::new(0.8_f32, gi));
    let mini = |cx: f32, cy: f32, mask: u16| {
        let c = pt(cx, cy);
        let down = on(mask);
        painter.circle_filled(c, 2.5 * s, if down { GOOD } else { dim(Color32::from_rgb(70, 78, 92)) });
        painter.circle_stroke(c, 2.5 * s, Stroke::new(0.8_f32, Color32::from_gray(25)));
        c
    };
    let c = mini(43.5, 26.0, 1 << 5);
    let ink = if on(1 << 5) { Color32::BLACK } else { Color32::from_gray(205) };
    painter.rect_stroke(Rect::from_center_size(c + Vec2::new(-0.35, 0.35) * s, Vec2::splat(1.5) * s), 0.0, Stroke::new(0.7_f32, ink), egui::StrokeKind::Middle);
    painter.rect_stroke(Rect::from_center_size(c + Vec2::new(0.35, -0.35) * s, Vec2::splat(1.5) * s), 0.0, Stroke::new(0.7_f32, ink), egui::StrokeKind::Middle);
    let c = mini(56.5, 26.0, 1 << 4);
    let ink = if on(1 << 4) { Color32::BLACK } else { Color32::from_gray(205) };
    for k in -1..=1 {
        painter.line_segment([c + Vec2::new(-1.1, k as f32 * 0.8) * s, c + Vec2::new(1.1, k as f32 * 0.8) * s], Stroke::new(0.7_f32, ink));
    }
    text(pt(43.5, 30.4), "Back", 2.3, Color32::from_gray(130));
    text(pt(56.5, 30.4), "Start", 2.3, Color32::from_gray(130));

    if !live {
        text(pt(50.0, 36.0), "no signal", 5.5, Color32::from_gray(150));
    }
}

/// A card with the same look as the rest of the app, [w] wide including its padding.
fn panel<R>(ui: &mut egui::Ui, w: f32, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    egui::Frame::new().fill(CARD).stroke(Stroke::new(1.0_f32, Color32::from_rgb(40, 46, 57))).corner_radius(14.0).inner_margin(14.0).show(ui, |ui| {
        ui.set_width((w - 30.0).max(100.0));
        add(ui)
    }).inner
}
