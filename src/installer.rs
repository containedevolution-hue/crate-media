#![cfg_attr(windows, windows_subsystem = "windows")]
#![allow(unused_crate_dependencies)]

#[cfg(windows)]
fn main() {
    let result = install();
    let (message,flags,code) = match result {
        Ok(()) => ("Crate media is installed. Open Crate media from the Windows Start menu. Use Add media folders for a private media folder. Internet access needs the secure address setup described in the manual.".to_string(),0x40,0),
        Err(error) => (format!("Crate media installation did not finish. {error:#}"),0x10,1),
    };
    let text: Vec<u16> = message.encode_utf16().chain(Some(0)).collect();
    let title: Vec<u16> = "Crate media setup".encode_utf16().chain(Some(0)).collect();
    #[link(name = "user32")]
    unsafe extern "system" {
        fn MessageBoxW(window: isize, text: *const u16, title: *const u16, flags: u32) -> i32;
    }
    unsafe {
        MessageBoxW(0, text.as_ptr(), title.as_ptr(), flags);
    }
    std::process::exit(code);
}

#[cfg(windows)]
fn install() -> anyhow::Result<()> {
    use anyhow::{Context, bail};
    use std::{
        fs,
        os::windows::process::CommandExt,
        path::PathBuf,
        process::{Command, Stdio},
    };
    let mut bytes = [0u8; 24];
    getrandom::fill(&mut bytes)
        .map_err(|_| anyhow::anyhow!("Could not create a private setup folder."))?;
    let id: String = bytes.iter().map(|b| format!("{b:02x}")).collect();
    let root =
        PathBuf::from(std::env::var_os("LOCALAPPDATA").context("LocalAppData is unavailable.")?)
            .join("Crate media")
            .join("setup");
    fs::create_dir_all(&root)?;
    let dir = root.join(id);
    fs::create_dir(&dir)?;
    let payload = dir.join("payload.zip");
    let script = dir.join("install.ps1");
    let log = dir.join("setup.log");
    fs::write(&payload, include_bytes!(env!("CRATE_INSTALL_PAYLOAD")))?;
    fs::write(&script, include_bytes!("../scripts/install.ps1"))?;
    let shell =
        PathBuf::from(std::env::var_os("SystemRoot").unwrap_or_else(|| "C:\\Windows".into()))
            .join("System32/WindowsPowerShell/v1.0/powershell.exe");
    let output = fs::File::create(&log)?;
    let status = Command::new(shell)
        .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-File"])
        .arg(&script)
        .current_dir(&dir)
        .stdin(Stdio::null())
        .stdout(output.try_clone()?)
        .stderr(output)
        .creation_flags(0x08000000)
        .status()?;
    if !status.success() {
        let error_file = dir.join("setup-error.txt");
        let detail=fs::read_to_string(&error_file).ok().filter(|s|!s.trim().is_empty())
            .or_else(||fs::read_to_string(&log).ok().filter(|s|!s.trim().is_empty()))
            .unwrap_or_else(||format!("Windows setup exited with {}. If the administrator request was cancelled, run setup again and approve it.",status));
        bail!(
            "{}\n\nSetup details: {}",
            detail.chars().take(1800).collect::<String>(),
            if error_file.exists() { error_file } else { log }.display()
        )
    }
    fs::remove_file(payload)?;
    fs::remove_file(script)?;
    Ok(())
}

#[cfg(not(windows))]
fn main() {
    eprintln!("The installer is for Windows x64.");
}
