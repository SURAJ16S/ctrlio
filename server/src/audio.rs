//! PC audio capture for phones that ask for it (PROTOCOL.md, audio).
//!
//! Uses Windows' own loopback capture of the default output device, so nothing extra is installed and the
//! PC keeps playing as usual. The device is opened only while a phone wants audio. Samples are asked for as
//! 48 kHz stereo signed 16-bit (lossless "CD quality"); Windows converts whatever the device uses.
//! Each 5 ms slice goes straight to the network: no codec, no extra buffering.
use crate::proto::AUDIO_FRAMES_PER_PACKET;
use crate::server::Server;
use std::net::UdpSocket;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use windows::core::Result;
use windows::Win32::Media::Audio::*;
use windows::Win32::System::Com::*;

const FRAME_BYTES: usize = AUDIO_FRAMES_PER_PACKET * 4;

pub fn spawn(server: Arc<Mutex<Server>>, sock: UdpSocket, stop: Arc<AtomicBool>) {
    let _ = std::thread::Builder::new().name("audio-capture".into()).spawn(move || {
        let mut aseq: u32 = 0;
        while !stop.load(Ordering::Relaxed) {
            if !server.lock().map(|s| s.audio_wanted()).unwrap_or(false) {
                std::thread::sleep(Duration::from_millis(100));
                continue;
            }
            // Any failure (device unplugged, default device changed) just reopens the capture.
            if let Err(e) = capture(&server, &sock, &stop, &mut aseq) {
                eprintln!("audio capture: {e}");
                std::thread::sleep(Duration::from_millis(500));
            }
        }
    });
}

fn capture(server: &Arc<Mutex<Server>>, sock: &UdpSocket, stop: &AtomicBool, aseq: &mut u32) -> Result<()> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        // 1 ms timer resolution so the 1 ms sleeps below really are ~1 ms.
        windows::Win32::Media::timeBeginPeriod(1);
        let mut task = 0u32;
        let mmcss = windows::Win32::System::Threading::AvSetMmThreadCharacteristicsW(windows::core::w!("Pro Audio"), &mut task);

        let r = run(server, sock, stop, aseq);

        windows::Win32::Media::timeEndPeriod(1);
        if let Ok(h) = mmcss {
            let _ = windows::Win32::System::Threading::AvRevertMmThreadCharacteristics(h);
        }
        r
    }
}

unsafe fn run(server: &Arc<Mutex<Server>>, sock: &UdpSocket, stop: &AtomicBool, aseq: &mut u32) -> Result<()> {
    let en: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
    let dev = en.GetDefaultAudioEndpoint(eRender, eConsole)?;
    let client: IAudioClient = dev.Activate(CLSCTX_ALL, None)?;
    let fmt = WAVEFORMATEX {
        wFormatTag: WAVE_FORMAT_PCM as u16,
        nChannels: 2,
        nSamplesPerSec: 48_000,
        nAvgBytesPerSec: 48_000 * 4,
        nBlockAlign: 4,
        wBitsPerSample: 16,
        cbSize: 0,
    };
    client.Initialize(
        AUDCLNT_SHAREMODE_SHARED,
        AUDCLNT_STREAMFLAGS_LOOPBACK | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY,
        200_000, // 20 ms engine buffer
        0,
        &fmt,
        None,
    )?;
    let cap: IAudioCaptureClient = client.GetService()?;
    client.Start()?;

    let mut acc: Vec<u8> = Vec::with_capacity(FRAME_BYTES * 4);
    let mut last_check = Instant::now();
    let result = (|| -> Result<()> {
        while !stop.load(Ordering::Relaxed) {
            std::thread::sleep(Duration::from_millis(1));
            loop {
                let n = cap.GetNextPacketSize()?;
                if n == 0 {
                    break;
                }
                let mut p: *mut u8 = std::ptr::null_mut();
                let (mut frames, mut flags) = (0u32, 0u32);
                cap.GetBuffer(&mut p, &mut frames, &mut flags, None, None)?;
                let len = frames as usize * 4;
                if flags & AUDCLNT_BUFFERFLAGS_SILENT.0 as u32 != 0 {
                    acc.resize(acc.len() + len, 0);
                } else {
                    acc.extend_from_slice(std::slice::from_raw_parts(p, len));
                }
                cap.ReleaseBuffer(frames)?;
            }
            while acc.len() >= FRAME_BYTES {
                let outs = match server.lock() {
                    Ok(mut s) => s.audio_packets(*aseq, &acc[..FRAME_BYTES]),
                    Err(_) => return Ok(()),
                };
                *aseq = aseq.wrapping_add(1);
                for o in outs {
                    let _ = sock.send_to(&o.data, o.to);
                }
                acc.drain(..FRAME_BYTES);
            }
            // Never let a stalled network or a long pause build up old audio: keep at most ~20 ms queued.
            if acc.len() > FRAME_BYTES * 4 {
                let keep = FRAME_BYTES * 2;
                acc.drain(..acc.len() - keep);
            }
            if last_check.elapsed() > Duration::from_millis(500) {
                last_check = Instant::now();
                if !server.lock().map(|s| s.audio_wanted()).unwrap_or(false) {
                    return Ok(()); // nobody listening any more: release the device
                }
            }
        }
        Ok(())
    })();
    let _ = client.Stop();
    result
}
