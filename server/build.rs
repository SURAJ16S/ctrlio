// Gives the .exe files the Ctrlio controller icon in Explorer, the taskbar and the Start menu.
fn main() {
    #[cfg(windows)]
    {
        let mut res = winresource::WindowsResource::new();
        res.set_icon("assets/icon.ico");
        res.set("ProductName", "Ctrlio");
        res.set("FileDescription", "Ctrlio PC server");
        if let Err(e) = res.compile() {
            println!("cargo:warning=could not embed the icon: {e}");
        }
    }
}
