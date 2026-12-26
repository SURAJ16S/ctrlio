//! Who is using our UDP port? Lets the apps say "Ctrlio is already running" and offer to close it,
//! instead of a bare "address already in use" error.
use windows::core::PWSTR;
use windows::Win32::Foundation::CloseHandle;
use windows::Win32::NetworkManagement::IpHelper::{GetExtendedUdpTable, MIB_UDPTABLE_OWNER_PID, UDP_TABLE_OWNER_PID};
use windows::Win32::Networking::WinSock::AF_INET;
use windows::Win32::System::Threading::{OpenProcess, QueryFullProcessImageNameW, TerminateProcess, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_TERMINATE};

#[derive(Clone, Debug)]
pub struct Owner {
    pub pid: u32,
    /// File name only, e.g. `ctrlio-server.exe` (empty if Windows would not tell us).
    pub exe: String,
}

impl Owner {
    /// One of our own programs (the console server or the GUI), as opposed to some other app.
    pub fn is_ctrlio(&self) -> bool {
        self.exe.to_ascii_lowercase().starts_with("ctrlio")
    }
}

/// The process that has `port` bound over UDP/IPv4, if any (never this process).
pub fn udp_port_owner(port: u16) -> Option<Owner> {
    unsafe {
        let mut size = 0u32;
        let _ = GetExtendedUdpTable(None, &mut size, false, AF_INET.0 as u32, UDP_TABLE_OWNER_PID, 0);
        let mut buf = vec![0u8; size as usize + 1024];
        let mut size = buf.len() as u32;
        if GetExtendedUdpTable(Some(buf.as_mut_ptr() as *mut _), &mut size, false, AF_INET.0 as u32, UDP_TABLE_OWNER_PID, 0) != 0 {
            return None;
        }
        let table = &*(buf.as_ptr() as *const MIB_UDPTABLE_OWNER_PID);
        let rows = std::slice::from_raw_parts(table.table.as_ptr(), table.dwNumEntries as usize);
        for r in rows {
            if u16::from_be((r.dwLocalPort & 0xFFFF) as u16) == port && r.dwOwningPid != std::process::id() {
                return Some(Owner { pid: r.dwOwningPid, exe: exe_name(r.dwOwningPid) });
            }
        }
        None
    }
}

fn exe_name(pid: u32) -> String {
    unsafe {
        let Ok(h) = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) else { return String::new() };
        let mut buf = [0u16; 520];
        let mut len = buf.len() as u32;
        let ok = QueryFullProcessImageNameW(h, PROCESS_NAME_WIN32, PWSTR(buf.as_mut_ptr()), &mut len).is_ok();
        let _ = CloseHandle(h);
        if !ok {
            return String::new();
        }
        let full = String::from_utf16_lossy(&buf[..len as usize]);
        full.rsplit(['\\', '/']).next().unwrap_or("").to_string()
    }
}

/// End a process (used to close another Ctrlio that holds the port). Only call for `Owner::is_ctrlio()`.
pub fn terminate(pid: u32) -> bool {
    unsafe {
        let Ok(h) = OpenProcess(PROCESS_TERMINATE, false, pid) else { return false };
        let ok = TerminateProcess(h, 0).is_ok();
        let _ = CloseHandle(h);
        ok
    }
}

/// Wait (up to `ms`) for `port` to become free.
pub fn wait_free(port: u16, ms: u64) -> bool {
    let end = std::time::Instant::now() + std::time::Duration::from_millis(ms);
    while std::time::Instant::now() < end {
        if udp_port_owner(port).is_none() {
            return true;
        }
        std::thread::sleep(std::time::Duration::from_millis(50));
    }
    udp_port_owner(port).is_none()
}
