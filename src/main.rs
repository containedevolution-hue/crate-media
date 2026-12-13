mod api;
mod config;
mod db;
mod games;
mod library;
mod platform;
mod playback;
mod transfers;
use anyhow::Result;

fn main() -> Result<()> {
    let action = std::env::args().nth(1).unwrap_or_else(|| "serve".into());
    match action.as_str() {
        "manage" => platform::manage(),
        "service" => {
            #[cfg(windows)]
            {
                platform::dispatch()
            }
            #[cfg(not(windows))]
            {
                anyhow::bail!("Windows service mode is only available on Windows.")
            }
        }
        "serve" => tokio::runtime::Runtime::new()?.block_on(serve()),
        "--version" => {
            println!("Crate media {}", env!("CARGO_PKG_VERSION"));
            Ok(())
        }
        _ => anyhow::bail!("Use serve, manage, service or --version."),
    }
}

async fn serve() -> Result<()> {
    let state = config::State::open()?;
    // Cached streams are disposable, never originals. Only immediate directories with our
    // random session-name format can be removed, and junctions/symlinks are not traversed.
    if let Ok(entries) = std::fs::read_dir(state.dir.join("cache")) {
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().to_string();
            let _ = playback::clean_cache(&state, &name);
        }
    }
    tokio::spawn(platform::network(state.clone()));
    tokio::spawn(playback::housekeeping(state.clone()));
    let scanner = state.clone();
    tokio::spawn(async move {
        loop {
            library::scan(scanner.clone()).await;
            tokio::time::sleep(std::time::Duration::from_secs(90)).await;
        }
    });
    let listener = tokio::net::TcpListener::bind(("127.0.0.1", config::PORT)).await?;
    println!("Crate media is running. Use the Crate media shortcut to open your library.");
    let shutdown_state = state.clone();
    axum::serve(listener,api::router(state.clone())).with_graceful_shutdown(async move{
        loop{tokio::select!{_=tokio::signal::ctrl_c()=>break,_=tokio::time::sleep(std::time::Duration::from_millis(300))=>{if platform::STOP.load(std::sync::atomic::Ordering::SeqCst){break}}}}
        platform::STOP.store(true,std::sync::atomic::Ordering::SeqCst);
        let active:Vec<_>=shutdown_state.sessions.lock().await.iter().map(|(id,s)|(id.clone(),s.device.clone())).collect();
        for(id,device)in active{let _=playback::stop(&shutdown_state,&id,&device).await;}
    }).await?;
    platform::STOP.store(true, std::sync::atomic::Ordering::SeqCst);
    let active: Vec<_> = state
        .sessions
        .lock()
        .await
        .iter()
        .map(|(k, s)| (k.clone(), s.device.clone()))
        .collect();
    for (id, device) in active {
        let _ = playback::stop(&state, &id, &device).await;
    }
    Ok(())
}
