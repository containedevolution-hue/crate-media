use crate::config::{PORT, State};
use std::sync::atomic::{AtomicBool, Ordering};
pub static STOP: AtomicBool = AtomicBool::new(false);

pub fn manage() -> anyhow::Result<()> {
    let key = std::fs::read_to_string(crate::config::data_dir().join("owner.key"))?;
    let address = format!("http://127.0.0.1:{PORT}/#owner={}", key.trim());
    #[cfg(windows)]
    std::process::Command::new("rundll32.exe")
        .arg("url.dll,FileProtocolHandler")
        .arg(address)
        .spawn()?;
    #[cfg(not(windows))]
    std::process::Command::new("xdg-open")
        .arg(address)
        .spawn()?;
    Ok(())
}

pub async fn network(state: State) {
    let mut previous = String::new();
    let mut caddy: Option<tokio::process::Child> = None;
    let mut dns_tick = 0;
    loop {
        if STOP.load(Ordering::SeqCst) {
            if let Some(mut child) = caddy {
                let _ = child.kill().await;
            }
            break;
        }
        let config = state.config.read().await.clone();
        let fingerprint = format!("{}|{}", config.public_url, config.caddy);
        let exited = if let Some(child) = &mut caddy {
            child.try_wait().ok().flatten().is_some()
        } else {
            false
        };
        if previous != fingerprint || exited {
            dns_tick = 0;
            previous = fingerprint;
            if let Some(mut child) = caddy.take() {
                let _ = child.kill().await;
            }
            if !config.public_url.is_empty() && !config.caddy.is_empty() {
                if let Ok(url) = url::Url::parse(&config.public_url) {
                    if let Some(host) = url.host_str() {
                        // The owner opts in on this computer. Keep every other path on Crate.
                        let inbox = if state.dir.join("listening-inbox.enabled").is_file() {
                            " @inbox path /listening/v1/pair /listening/v1/replies\n reverse_proxy @inbox 127.0.0.1:43822\n"
                        } else {
                            ""
                        };
                        let settings = format!(
                            "{{\n admin off\n}}\n{host} {{\n @management path /api/v1/admin /api/v1/admin/*\n respond @management 403\n{inbox} reverse_proxy 127.0.0.1:{PORT}\n header -Server\n}}\n"
                        );
                        let path = state.dir.join("Caddyfile");
                        let _ = tokio::fs::write(&path, settings).await;
                        let log = std::fs::OpenOptions::new()
                            .create(true)
                            .append(true)
                            .open(state.dir.join("https.log"));
                        if let Ok(log) = log {
                            let spawn = tokio::process::Command::new(&config.caddy)
                                .args(["run", "--config"])
                                .arg(path)
                                .args(["--adapter", "caddyfile"])
                                .env("XDG_DATA_HOME", state.dir.join("https-data"))
                                .env("XDG_CONFIG_HOME", state.dir.join("https-config"))
                                .stdout(std::process::Stdio::null())
                                .stderr(log)
                                .kill_on_drop(true)
                                .spawn();
                            match spawn {
                                Ok(child) => {
                                    caddy = Some(child);
                                    set_network(
                                        &state,
                                        "HTTPS is starting. Certificates require the hostname and router forwarding to be ready.",
                                    );
                                }
                                Err(_) => {
                                    previous.clear();
                                    set_network(
                                        &state,
                                        "Caddy could not start. Check its program path in server settings.",
                                    );
                                }
                            }
                        }
                    }
                }
            } else {
                set_network(
                    &state,
                    "Local server ready. Set up the secure internet address to connect your phone.",
                );
            }
        }
        if dns_tick % 30 == 0 && !config.duckdns_name.is_empty() && !config.duckdns_token.is_empty()
        {
            let client = reqwest::Client::builder()
                .timeout(std::time::Duration::from_secs(12))
                .build();
            if let Ok(client) = client {
                let response = client
                    .get("https://www.duckdns.org/update")
                    .query(&[
                        ("domains", config.duckdns_name.as_str()),
                        ("token", config.duckdns_token.as_str()),
                        ("ip", ""),
                    ])
                    .send()
                    .await;
                let success = match response {
                    Ok(r) => r.text().await.map(|s| s.trim() == "OK").unwrap_or(false),
                    Err(_) => false,
                };
                set_network(
                    &state,
                    if success {
                        "Home address updated. HTTPS requires ports 80 and 443 forwarded to this computer."
                    } else {
                        "The home address could not be updated. Check the DuckDNS name, token and internet connection."
                    },
                );
            }
        }
        dns_tick += 1;
        for _ in 0..10 {
            if STOP.load(Ordering::SeqCst) {
                break;
            }
            tokio::time::sleep(std::time::Duration::from_secs(1)).await;
        }
    }
}
fn set_network(state: &State, message: &str) {
    let _ = std::fs::write(
        state.dir.join("network-status.json"),
        serde_json::json!({"message":message,"updated":crate::config::now()}).to_string(),
    );
}

#[cfg(windows)]
pub fn dispatch() -> anyhow::Result<()> {
    windows_service::service_dispatcher::start("CrateMedia", ffi_service_main)?;
    Ok(())
}
#[cfg(windows)]
windows_service::define_windows_service!(ffi_service_main, service_main);
#[cfg(windows)]
fn service_main(_: Vec<std::ffi::OsString>) {
    use windows_service::{
        service::{
            ServiceControl, ServiceControlAccept, ServiceExitCode, ServiceState, ServiceStatus,
            ServiceType,
        },
        service_control_handler::{self, ServiceControlHandlerResult},
    };
    let Ok(handle) = service_control_handler::register("CrateMedia", |event| match event {
        ServiceControl::Stop | ServiceControl::Shutdown => {
            STOP.store(true, Ordering::SeqCst);
            ServiceControlHandlerResult::NoError
        }
        ServiceControl::Interrogate => ServiceControlHandlerResult::NoError,
        _ => ServiceControlHandlerResult::NotImplemented,
    }) else {
        return;
    };
    let status = |state| ServiceStatus {
        service_type: ServiceType::OWN_PROCESS,
        current_state: state,
        controls_accepted: ServiceControlAccept::STOP | ServiceControlAccept::SHUTDOWN,
        exit_code: ServiceExitCode::Win32(0),
        checkpoint: 0,
        wait_hint: std::time::Duration::default(),
        process_id: None,
    };
    let _ = handle.set_service_status(status(ServiceState::Running));
    let result = tokio::runtime::Runtime::new().and_then(|runtime| {
        runtime
            .block_on(crate::serve())
            .map_err(std::io::Error::other)
    });
    if let Err(error) = result {
        let _ = std::fs::write(
            crate::config::data_dir().join("startup-error.log"),
            format!("{error:#}"),
        );
    }
    let _ = handle.set_service_status(status(ServiceState::Stopped));
}
