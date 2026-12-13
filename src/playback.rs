use crate::{
    config::{State, now, secret},
    db, library,
};
use anyhow::{Result, anyhow};
use axum::{
    body::Body,
    http::{HeaderMap, StatusCode, header},
    response::{IntoResponse, Response},
};
use serde::Deserialize;
use serde_json::{Value, json};
use std::path::{Path, PathBuf};
use tokio::io::{AsyncReadExt, AsyncSeekExt};

pub struct Session {
    pub device: String,
    pub item: String,
    pub mode: String,
    pub last: i64,
    pub dir: PathBuf,
    pub child: Option<tokio::process::Child>,
    pub _permit: Option<tokio::sync::OwnedSemaphorePermit>,
    pub fallback: Vec<Vec<std::ffi::OsString>>,
    pub ffmpeg: String,
}
#[derive(Deserialize)]
pub struct Start {
    pub item_id: String,
    #[serde(default)]
    pub position: f64,
    #[serde(default)]
    pub native: bool,
    #[serde(default)]
    pub codecs: Vec<String>,
    #[serde(default)]
    pub quality: String,
    pub audio_index: Option<i64>,
    pub subtitle_index: Option<i64>,
}

pub async fn start(state: &State, device: &str, p: Start) -> Result<Value> {
    let item = db::item(&state.db.lock().unwrap(), &p.item_id)?;
    anyhow::ensure!(item.kind != "games", "Open this cartridge in the game player.");
    let file = library::validated(state, &item)?;
    let position = if p.position.is_finite() {
        p.position.clamp(0.0, item.duration.max(0.0))
    } else {
        0.0
    };
    let id = secret();
    let dir = state.dir.join("cache").join(&id);
    let config = state.config.read().await.clone();
    let music = item.kind == "music";
    let container = item.container.as_str();
    let video_ok = music || p.codecs.iter().any(|c| c == &item.video);
    let audio_ok = item.audio.is_empty() || p.codecs.iter().any(|c| c == &item.audio);
    let text_sub = p
        .subtitle_index
        .and_then(|i| {
            item.streams["subtitles"]
                .as_array()?
                .iter()
                .find(|s| s["index"] == i)
        })
        .map(|s| {
            ["subrip", "ass", "ssa", "webvtt", "mov_text"]
                .contains(&s["codec_name"].as_str().unwrap_or(""))
        })
        .unwrap_or(false);
    let image_sub = p.subtitle_index.is_some() && !text_sub;
    let original = video_ok
        && audio_ok
        && p.audio_index.is_none()
        && !image_sub
        && (p.quality.is_empty() || p.quality == "auto" || p.quality == "original");
    let browser_container = if music {
        ["mp3", "flac", "wav", "ogg", "mov,mp4,m4a,3gp,3g2,mj2"]
            .iter()
            .any(|c| container.contains(c))
    } else {
        container.contains("mp4") || container.contains("webm")
    };
    let direct = original && (p.native || browser_container);
    let mode = if direct {
        "direct"
    } else if video_ok
        && audio_ok
        && !image_sub
        && (p.quality.is_empty() || p.quality == "auto" || p.quality == "original")
    {
        "remux"
    } else {
        "convert"
    };
    let permit = if direct {
        None
    } else {
        Some(state.conversions.clone().try_acquire_owned().map_err(|_| {
            anyhow!("Two streams are being prepared. Stop one before starting another.")
        })?)
    };
    tokio::fs::create_dir_all(&dir).await?;
    let mut subtitle_url = Value::Null;
    if text_sub {
        let idx = p.subtitle_index.unwrap();
        let mut command = tokio::process::Command::new(&config.ffmpeg);
        command.args(["-hide_banner", "-loglevel", "error", "-nostdin"]);
        if !direct {
            command.args(["-ss", &format!("{position:.3}")]);
        }
        command
            .arg("-i")
            .arg(&file)
            .args(["-map", &format!("0:{idx}"), "-c:s", "webvtt", "-y"])
            .arg(dir.join("subtitles.vtt"))
            .kill_on_drop(true);
        if let Ok(Ok(status)) =
            tokio::time::timeout(std::time::Duration::from_secs(20), command.status()).await
        {
            if status.success() {
                subtitle_url = json!(format!("/api/v1/playback/{id}/subtitles.vtt"));
            }
        }
    }
    let mut child = None;
    let mut fallback = Vec::new();
    let offset = if direct { 0.0 } else { position };
    if !direct {
        let mut command = tokio::process::Command::new(&config.ffmpeg);
        command
            .args([
                "-hide_banner",
                "-loglevel",
                "error",
                "-nostdin",
                "-y",
                "-readrate",
                "1",
                "-readrate_initial_burst",
                "20",
                "-ss",
                &format!("{position:.3}"),
                "-i",
            ])
            .arg(&file);
        let audio_map = p
            .audio_index
            .map(|i| format!("0:{i}"))
            .unwrap_or_else(|| "0:a:0?".into());
        if image_sub {
            let idx = p.subtitle_index.unwrap();
            command.args([
                "-filter_complex",
                &format!(
                    "[0:v:0][0:{idx}]overlay,scale=-2:min({}\\,ih)[v]",
                    if p.quality == "720p" { 720 } else { 1080 }
                ),
                "-map",
                "[v]",
            ]);
        } else if !music {
            command.args(["-map", "0:v:0?"]);
        }
        command.args(["-map", &audio_map, "-sn"]);
        if mode == "remux" {
            command.args(["-c:v", "copy", "-c:a", "copy"]);
        } else {
            if !music
                && video_ok
                && !image_sub
                && (p.quality.is_empty() || p.quality == "auto" || p.quality == "original")
            {
                command.args(["-c:v", "copy"]);
            } else if !music {
                let height = if p.quality == "720p" { 720 } else { 1080 };
                if !image_sub {
                    command.args(["-vf", &format!("scale=-2:min({height}\\,ih)")]);
                }
                command.args([
                    "-c:v",
                    "h264_nvenc",
                    "-b:v",
                    if height == 720 { "3000k" } else { "6000k" },
                    "-pix_fmt",
                    "nv12",
                    "-g",
                    "48",
                ]);
            }
            command.args([
                "-c:a",
                "aac",
                "-b:a",
                if music { "256k" } else { "192k" },
                "-ac",
                "2",
            ]);
        }
        if mode == "remux" && music {
            command.args(["-c:a", "aac", "-b:a", "256k"]);
        }
        command
            .args([
                "-f",
                "hls",
                "-hls_time",
                "6",
                "-hls_list_size",
                "30",
                "-hls_delete_threshold",
                "6",
                "-hls_flags",
                "delete_segments+temp_file+independent_segments+program_date_time",
                "-hls_segment_type",
                "fmp4",
                "-hls_segment_filename",
            ])
            .arg(dir.join("part%08d.m4s"))
            .arg(dir.join("index.m3u8"))
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::from(std::fs::File::create(
                dir.join("conversion.log"),
            )?))
            .kill_on_drop(true);
        if command.as_std().get_args().any(|a| a == "h264_nvenc") {
            let args: Vec<_> = command
                .as_std()
                .get_args()
                .map(|a| a.to_os_string())
                .collect();
            for encoder in ["h264_mf", "libx264"] {
                fallback.push(
                    args.iter()
                        .map(|a| {
                            if a == "h264_nvenc" {
                                encoder.into()
                            } else {
                                a.clone()
                            }
                        })
                        .collect(),
                );
            }
        }
        let process = command
            .spawn()
            .map_err(|_| anyhow!("FFmpeg is unavailable. Open server settings on the computer."))?;
        child = Some(process);
    }
    state.sessions.lock().await.insert(
        id.clone(),
        Session {
            device: device.into(),
            item: item.id.clone(),
            mode: mode.into(),
            last: now(),
            dir,
            child,
            _permit: permit,
            fallback,
            ffmpeg: config.ffmpeg,
        },
    );
    Ok(
        json!({"id":id,"item":item,"mode":mode,"offset":offset,"position":position,"url":format!("/api/v1/playback/{id}/{}",if direct{"original"}else{"index.m3u8"}),"subtitle_url":subtitle_url}),
    )
}

pub async fn stop(state: &State, id: &str, device: &str) -> Result<()> {
    let mut sessions = state.sessions.lock().await;
    if let Some(s) = sessions.get(id) {
        if s.device != device {
            return Err(anyhow!("Not your playback session."));
        }
    }
    if let Some(mut s) = sessions.remove(id) {
        if let Some(child) = &mut s.child {
            let _ = child.kill().await;
        }
        drop(s);
        let _ = clean_cache(state, id);
    }
    Ok(())
}

pub fn device_valid(state: &State, id: &str) -> bool {
    id == "owner"
        || state
            .db
            .lock()
            .unwrap()
            .query_row("SELECT revoked FROM devices WHERE id=?1", [id], |r| {
                r.get::<_, i64>(0)
            })
            .map(|v| v == 0)
            .unwrap_or(false)
}

pub async fn serve(
    state: &State,
    id: &str,
    name: &str,
    device: &str,
    headers: &HeaderMap,
) -> Result<Response> {
    if name.contains('/') || name.contains('\\') || name.contains("..") || name.starts_with('.') {
        return Err(anyhow!("Invalid stream request."));
    }
    let (item_id, dir, mode) = {
        let mut sessions = state.sessions.lock().await;
        let s = sessions
            .get_mut(id)
            .ok_or_else(|| anyhow!("Playback expired. Press Play to resume."))?;
        if s.device != device {
            return Err(anyhow!("Not your playback session."));
        }
        s.last = now();
        (s.item.clone(), s.dir.clone(), s.mode.clone())
    };
    if name == "original" && mode == "direct" {
        let item = db::item(&state.db.lock().unwrap(), &item_id)?;
        let path = library::validated(state, &item)?;
        return file_response(state, &path, device, headers, false).await;
    }
    let allowed = name == "index.m3u8"
        || name == "init.mp4"
        || name == "subtitles.vtt"
        || (name.starts_with("part")
            && name.ends_with(".m4s")
            && name[4..name.len() - 4].chars().all(|c| c.is_ascii_digit()));
    if !allowed {
        return Err(anyhow!("Unknown stream part."));
    }
    let path = dir.join(name);
    for _ in 0..150 {
        if tokio::fs::metadata(&path).await.is_ok() {
            break;
        }
        let mut sessions = state.sessions.lock().await;
        let s = sessions
            .get_mut(id)
            .ok_or_else(|| anyhow!("Playback ended."))?;
        if name == "index.m3u8"
            && s.child
                .as_mut()
                .is_some_and(|c| c.try_wait().ok().flatten().is_some())
        {
            if s.fallback.is_empty() {
                return Err(anyhow!(
                    "The computer could not prepare this stream. Try another audio track or check the installed FFmpeg encoders."
                ));
            }
            let args = s.fallback.remove(0);
            let mut cmd = tokio::process::Command::new(&s.ffmpeg);
            cmd.args(args)
                .stdout(std::process::Stdio::null())
                .stderr(
                    std::fs::OpenOptions::new()
                        .append(true)
                        .open(s.dir.join("conversion.log"))?,
                )
                .kill_on_drop(true);
            s.child = Some(cmd.spawn()?);
        }
        drop(sessions);
        tokio::time::sleep(std::time::Duration::from_millis(100)).await;
    }
    if name == "index.m3u8" {
        let bytes=tokio::fs::read(path).await.map_err(|_|anyhow!("The computer could not prepare this stream. Try Original quality or another audio track."))?;
        return Ok((
            [
                (header::CONTENT_TYPE, "application/vnd.apple.mpegurl"),
                (header::CACHE_CONTROL, "no-store"),
            ],
            bytes,
        )
            .into_response());
    }
    file_response(state, &path, device, headers, true).await
}

pub(crate) async fn file_response(
    state: &State,
    path: &Path,
    device: &str,
    headers: &HeaderMap,
    temporary: bool,
) -> Result<Response> {
    let mut file = tokio::fs::File::open(path).await?;
    let size = file.metadata().await?.len();
    let mut start = 0;
    let mut end = size.saturating_sub(1);
    let mut partial = false;
    if let Some(range) = headers.get(header::RANGE).and_then(|h| h.to_str().ok()) {
        if !range.starts_with("bytes=") || range.contains(',') {
            return Ok((
                StatusCode::RANGE_NOT_SATISFIABLE,
                [(header::CONTENT_RANGE, format!("bytes */{size}"))],
            )
                .into_response());
        }
        let parts = range[6..]
            .split_once('-')
            .ok_or_else(|| anyhow!("Invalid byte range."))?;
        if parts.0.is_empty() {
            let count = parts.1.parse::<u64>()?;
            if count == 0 {
                return Err(anyhow!("Invalid byte range."));
            }
            start = size.saturating_sub(count);
        } else {
            start = parts.0.parse()?;
            if !parts.1.is_empty() {
                end = parts.1.parse::<u64>()?.min(end)
            }
        }
        if start >= size || end < start {
            return Ok((
                StatusCode::RANGE_NOT_SATISFIABLE,
                [(header::CONTENT_RANGE, format!("bytes */{size}"))],
            )
                .into_response());
        }
        partial = true;
    }
    file.seek(std::io::SeekFrom::Start(start)).await?;
    let count = if size == 0 { 0 } else { end - start + 1 };
    let state = state.clone();
    let device = device.to_owned();
    let stream = async_stream::try_stream! {
        let mut remaining=count;let mut buffer=vec![0u8;65536];let mut checked=0;
        while remaining>0 {
            if now()!=checked{checked=now();if crate::platform::STOP.load(std::sync::atomic::Ordering::SeqCst)||!device_valid(&state,&device){Err(std::io::Error::new(std::io::ErrorKind::PermissionDenied,"Playback access ended"))?;}}
            let n=file.read(&mut buffer[..remaining.min(65536) as usize]).await?;if n==0{break}remaining-=n as u64;yield bytes::Bytes::copy_from_slice(&buffer[..n]);
        }
    };
    let content_type = if path.extension().is_some_and(|x| x == "m4s") {
        "video/iso.segment".to_owned()
    } else if path.extension().is_some_and(|x| x == "vtt") {
        "text/vtt".into()
    } else {
        mime_guess::from_path(path)
            .first_or_octet_stream()
            .to_string()
    };
    let mut response = Response::builder()
        .status(if partial {
            StatusCode::PARTIAL_CONTENT
        } else {
            StatusCode::OK
        })
        .header(header::CONTENT_TYPE, content_type)
        .header(header::CONTENT_LENGTH, count)
        .header(header::ACCEPT_RANGES, "bytes")
        .header(
            header::CACHE_CONTROL,
            if temporary {
                "no-store"
            } else {
                "private, no-store"
            },
        );
    if partial {
        response = response.header(header::CONTENT_RANGE, format!("bytes {start}-{end}/{size}"));
    }
    let stream = futures_util::StreamExt::map(stream, |v: std::io::Result<bytes::Bytes>| v);
    Ok(response.body(Body::from_stream(stream))?)
}

pub async fn housekeeping(state: State) {
    loop {
        crate::transfers::cleanup(&state).await;
        tokio::time::sleep(std::time::Duration::from_secs(30)).await;
        let expired: Vec<(String, String)> = {
            let s = state.sessions.lock().await;
            s.iter()
                .filter(|(_, s)| now() - s.last > 180 || !device_valid(&state, &s.device))
                .map(|(id, s)| (id.clone(), s.device.clone()))
                .collect()
        };
        for (id, device) in expired {
            let _ = stop(&state, &id, &device).await;
        }
        let limit = state.config.read().await.cache_limit_mb.max(256) * 1024 * 1024;
        let mut total = 0;
        let mut active: Vec<_> = {
            let s = state.sessions.lock().await;
            s.iter()
                .map(|(id, s)| (id.clone(), s.device.clone(), s.last))
                .collect()
        };
        for (id, _, _) in &active {
            if let Ok(files) = std::fs::read_dir(state.dir.join("cache").join(id)) {
                for f in files.flatten() {
                    total += f.metadata().map(|m| m.len()).unwrap_or(0)
                }
            }
        }
        active.sort_by_key(|s| s.2);
        if total > limit {
            for (id, device, _) in active {
                let _ = stop(&state, &id, &device).await;
            }
        }
        let _ = state
            .db
            .lock()
            .unwrap()
            .execute("DELETE FROM invitations WHERE expires<?1", [now()]);
        let _ = state
            .db
            .lock()
            .unwrap()
            .execute("DELETE FROM pending WHERE expires<?1", [now()]);
    }
}

// Never follow a junction or remove a computed path outside this server's cache.
pub fn clean_cache(state: &State, id: &str) -> Result<()> {
    if id.len() != 64 || !id.chars().all(|c| c.is_ascii_hexdigit()) {
        return Err(anyhow!("Invalid cache folder."));
    }
    let base = std::fs::canonicalize(state.dir.join("cache"))?;
    if base.parent() != Some(std::fs::canonicalize(&*state.dir)?.as_path()) {
        return Err(anyhow!("Cache is outside the server data directory."));
    }
    let target = base.join(id);
    let meta = std::fs::symlink_metadata(&target)?;
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        if meta.file_attributes() & 0x400 != 0 {
            return Err(anyhow!("Cache links are not removed."));
        }
    }
    if !meta.is_dir()
        || meta.file_type().is_symlink()
        || std::fs::canonicalize(&target)?.parent() != Some(base.as_path())
    {
        return Err(anyhow!("Cache folder is outside the server cache."));
    }
    // Only ordinary generated files belong in a playback folder. Refuse unexpected trees.
    for entry in std::fs::read_dir(&target)? {
        let entry = entry?;
        let meta = std::fs::symlink_metadata(entry.path())?;
        if !meta.is_file() || meta.file_type().is_symlink() {
            return Err(anyhow!("Unexpected cache entry."));
        }
        #[cfg(windows)]
        {
            use std::os::windows::fs::MetadataExt;
            if meta.file_attributes() & 0x400 != 0 {
                return Err(anyhow!("Unexpected cache link."));
            }
        }
    }
    std::fs::remove_dir_all(target)?;
    Ok(())
}
