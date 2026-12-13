use crate::{
    api::{ApiError, auth},
    config::{State, hash, now, secret},
    db, library, playback,
};
use axum::{
    Json, Router,
    body::Bytes,
    extract::{Path, Query, State as S},
    http::{HeaderMap, StatusCode, header},
    response::{IntoResponse, Response},
    routing::{get, post},
};
use rusqlite::params;
use serde::Deserialize;
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::{
    io::{Read, Write},
    path::PathBuf,
};

type Result<T = Response> = std::result::Result<T, ApiError>;
fn bad(e: impl std::fmt::Display) -> ApiError {
    ApiError(StatusCode::BAD_REQUEST, e.to_string())
}
pub fn routes() -> Router<State> {
    Router::new()
        .route("/api/v1/connection", get(connection))
        .route("/api/v1/items/{id}/download", get(download_info))
        .route("/api/v1/items/{id}/file", get(download))
        .route("/api/v1/transfers/uploads", post(begin))
        .route("/api/v1/transfers/uploads/{id}", get(status).put(chunk))
        .route("/api/v1/transfers/uploads/{id}/complete", post(complete))
}
async fn connection(S(s): S<State>, h: HeaderMap) -> Result {
    auth(&s, &h)?;
    let addresses: Vec<_> = local_ip_address::list_afinet_netifas()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|(name, ip)| match ip {
            std::net::IpAddr::V4(v) if v.is_private() => {
                Some(json!({"name":name,"address":v.to_string()}))
            }
            _ => None,
        })
        .collect();
    Ok(
        Json(json!({"addresses":addresses,"public_url":s.config.read().await.public_url}))
            .into_response(),
    )
}
fn file(s: &State, id: &str) -> Result<(PathBuf, Value)> {
    let item = db::item(&s.db.lock().unwrap(), id).map_err(bad)?;
    let path = library::validated(s, &item).map_err(bad)?;
    let m = path.metadata().map_err(bad)?;
    let modified = m
        .modified()
        .map_err(bad)?
        .duration_since(std::time::UNIX_EPOCH)
        .map_err(bad)?
        .as_nanos();
    let revision = hash(&format!("{id}|{}|{modified}", m.len()));
    let info = json!({"name":path.file_name().unwrap_or_default().to_string_lossy(),"size":m.len(),"revision":revision,"url":format!("/api/v1/items/{id}/file")});
    Ok((path, info))
}
async fn download_info(S(s): S<State>, h: HeaderMap, Path(id): Path<String>) -> Result {
    auth(&s, &h)?;
    Ok(Json(file(&s, &id)?.1).into_response())
}
async fn download(S(s): S<State>, h: HeaderMap, Path(id): Path<String>) -> Result {
    let device = auth(&s, &h)?;
    let (p, info) = file(&s, &id)?;
    let etag = format!("\"{}\"", info["revision"].as_str().unwrap());
    if h.get(header::IF_MATCH)
        .is_some_and(|v| v.as_bytes() != etag.as_bytes())
    {
        return Err(ApiError(
            StatusCode::PRECONDITION_FAILED,
            "The source changed. Start this download again.".into(),
        ));
    }
    let mut r = playback::file_response(&s, &p, &device, &h, false)
        .await
        .map_err(bad)?;
    r.headers_mut()
        .insert(header::ETAG, etag.parse().map_err(bad)?);
    Ok(r)
}
#[derive(Deserialize)]
struct Begin {
    request_id: String,
    name: String,
    kind: String,
    size: u64,
    sha256: String,
}
fn valid_name(name: &str, kind: &str) -> bool {
    if name.is_empty()
        || name.len() > 180
        || name.starts_with('.')
        || name.ends_with(['.', ' '])
        || name
            .chars()
            .any(|c| c.is_control() || "\\/:*?\"<>|".contains(c))
    {
        return false;
    }
    let stem = name.split('.').next().unwrap().to_uppercase();
    if [
        "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8",
        "COM9", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    ]
    .contains(&stem.as_str())
    {
        return false;
    }
    let ext = name.rsplit('.').next().unwrap_or("").to_lowercase();
    match kind {
        "games" => ["gb", "gbc"].contains(&ext.as_str()),
        "music" => [
            "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wma", "aiff", "alac",
        ]
        .contains(&ext.as_str()),
        "movies" | "tv" => [
            "mkv", "mp4", "m4v", "avi", "mov", "webm", "mpg", "mpeg", "ts", "m2ts", "vob", "wmv",
        ]
        .contains(&ext.as_str()),
        _ => false,
    }
}
fn owned_dir(s: &State, relative: &str) -> Result<PathBuf> {
    let root = std::fs::canonicalize(s.dir.as_path()).map_err(bad)?;
    let mut p = root.clone();
    for part in relative.split('/') {
        p.push(part);
        if !p.exists() {
            std::fs::create_dir(&p).map_err(bad)?;
        }
        let m = std::fs::symlink_metadata(&p).map_err(bad)?;
        #[cfg(windows)]
        {
            use std::os::windows::fs::MetadataExt;
            if m.file_attributes() & 0x400 != 0 {
                return Err(bad("The transfer folder must not be a link."));
            }
        }
        if m.file_type().is_symlink()
            || !m.is_dir()
            || !std::fs::canonicalize(&p).map_err(bad)?.starts_with(&root)
        {
            return Err(bad("Invalid transfer folder."));
        }
    }
    Ok(p)
}
fn space(s: &State, needed: u64) -> Result<()> {
    if fs2::available_space(s.dir.as_path()).map_err(bad)?
        < needed.saturating_add(256 * 1024 * 1024)
    {
        Err(bad("The home computer needs more free disk space."))
    } else {
        Ok(())
    }
}
#[derive(Clone)]
struct Upload {
    id: String,
    name: String,
    kind: String,
    size: u64,
    sha: String,
    final_name: String,
    item_id: String,
    finished: bool,
}
fn upload(s: &State, id: &str, device: &str) -> Result<Upload> {
    s.db.lock().unwrap().query_row("SELECT id,name,kind,size,sha,final_name,item_id,finished FROM uploads WHERE id=?1 AND device=?2",params![id,device],|r|Ok(Upload{id:r.get(0)?,name:r.get(1)?,kind:r.get(2)?,size:r.get(3)?,sha:r.get(4)?,final_name:r.get(5)?,item_id:r.get(6)?,finished:r.get::<_,i64>(7)?!=0})).map_err(|_|bad("Transfer not found for this device."))
}
fn partial(s: &State, u: &Upload) -> Result<PathBuf> {
    Ok(owned_dir(s, "transfers")?.join(format!("{}.partial", u.id)))
}
fn reply(s: &State, u: &Upload) -> Result {
    let offset = if u.finished {
        u.size
    } else {
        partial(s, u)?.metadata().map(|m| m.len()).unwrap_or(0)
    };
    Ok(Json(json!({"id":u.id,"offset":offset,"complete":u.finished,"item_id":u.item_id,"name":if u.final_name.is_empty(){&u.name}else{&u.final_name}})).into_response())
}
async fn begin(S(s): S<State>, h: HeaderMap, Json(b): Json<Begin>) -> Result {
    let device = auth(&s, &h)?;
    let _guard = s.transfers.lock().await;
    if !valid_name(&b.name, &b.kind)
        || b.size == 0
        || b.size > 100 * 1024 * 1024 * 1024
        || (b.kind == "games" && !(0x150..=16_000_000).contains(&b.size))
        || b.request_id.len() > 100
        || b.request_id.is_empty()
        || b.sha256.len() != 64
        || !b.sha256.bytes().all(|c| c.is_ascii_hexdigit())
    {
        return Err(bad(
            "Choose a game, movie, TV episode or music file with a regular filename (up to 100 GB).",
        ));
    }
    let old: Option<String> =
        s.db.lock()
            .unwrap()
            .query_row(
                "SELECT id FROM uploads WHERE device=?1 AND request=?2",
                params![device, b.request_id],
                |r| r.get(0),
            )
            .ok();
    if let Some(id) = old {
        let u = upload(&s, &id, &device)?;
        if u.name != b.name || u.size != b.size || u.sha != b.sha256 || u.kind != b.kind {
            return Err(bad("This transfer request belongs to a different file."));
        }
        return reply(&s, &u);
    }
    space(&s, b.size)?;
    let count: i64 =
        s.db.lock()
            .unwrap()
            .query_row("SELECT COUNT(*) FROM uploads WHERE finished=0", [], |r| {
                r.get(0)
            })
            .map_err(bad)?;
    if count >= 128 {
        return Err(bad("Finish the existing transfers before adding more."));
    }
    let id = secret();
    s.db.lock().unwrap().execute("INSERT INTO uploads(id,device,request,name,kind,size,sha,updated) VALUES(?1,?2,?3,?4,?5,?6,?7,?8)",params![id,device,b.request_id,b.name,b.kind,b.size,b.sha256,now()]).map_err(bad)?;
    reply(&s, &upload(&s, &id, &device)?)
}
async fn status(S(s): S<State>, h: HeaderMap, Path(id): Path<String>) -> Result {
    let d = auth(&s, &h)?;
    reply(&s, &upload(&s, &id, &d)?)
}
#[derive(Deserialize)]
struct Offset {
    offset: u64,
}
async fn chunk(
    S(s): S<State>,
    h: HeaderMap,
    Path(id): Path<String>,
    Query(q): Query<Offset>,
    bytes: Bytes,
) -> Result {
    let d = auth(&s, &h)?;
    let _guard = s.transfers.lock().await;
    let u = upload(&s, &id, &d)?;
    if u.finished {
        return reply(&s, &u);
    }
    if bytes.is_empty() || bytes.len() > 4 * 1024 * 1024 {
        return Err(bad("Use transfer chunks no larger than 4 MB."));
    }
    let p = partial(&s, &u)?;
    let mut f = std::fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(p)
        .map_err(bad)?;
    let len = f.metadata().map_err(bad)?.len();
    if len != q.offset || len + bytes.len() as u64 > u.size {
        return Err(ApiError(
            StatusCode::CONFLICT,
            "Resume from the transfer's current offset.".into(),
        ));
    }
    space(&s, bytes.len() as u64)?;
    f.write_all(&bytes).map_err(bad)?;
    f.sync_data().map_err(bad)?;
    s.db.lock()
        .unwrap()
        .execute(
            "UPDATE uploads SET updated=?1 WHERE id=?2",
            params![now(), id],
        )
        .map_err(bad)?;
    reply(&s, &u)
}
async fn complete(S(s): S<State>, h: HeaderMap, Path(id): Path<String>) -> Result {
    let d = auth(&s, &h)?;
    let _guard = s.transfers.lock().await;
    let mut u = upload(&s, &id, &d)?;
    if u.finished {
        return reply(&s, &u);
    }
    let p = partial(&s, &u)?;
    if p.metadata().map_err(bad)?.len() != u.size {
        return Err(bad("The file has not finished transferring."));
    }
    let verify = p.clone();
    let expected = u.sha.clone();
    tokio::task::spawn_blocking(move || -> std::result::Result<(), String> {
        let mut f = std::fs::File::open(verify).map_err(|e| e.to_string())?;
        let mut hash = Sha256::new();
        let mut b = [0u8; 1024 * 1024];
        loop {
            let n = f.read(&mut b).map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            hash.update(&b[..n]);
        }
        if format!("{:x}", hash.finalize()) != expected {
            Err("The file changed during transfer. Add it again.".into())
        } else {
            Ok(())
        }
    })
    .await
    .map_err(bad)?
    .map_err(bad)?;
    if u.kind == "games" {
        crate::games::validate(&p).map_err(bad)?;
    } else {
        let probe = s.config.read().await.ffprobe.clone();
        let output = tokio::time::timeout(
            std::time::Duration::from_secs(30),
            tokio::process::Command::new(probe)
                .args([
                    "-v",
                    "error",
                    "-show_entries",
                    "stream=codec_type",
                    "-of",
                    "json",
                ])
                .arg(&p)
                .kill_on_drop(true)
                .output(),
        )
        .await
        .map_err(bad)?
        .map_err(bad)?;
        let info: Value = serde_json::from_slice(&output.stdout)
            .map_err(|_| bad("The file could not be read as media."))?;
        if !output.status.success()
            || !info["streams"].as_array().is_some_and(|v| {
                v.iter()
                    .any(|x| x["codec_type"] == if u.kind == "music" { "audio" } else { "video" })
            })
        {
            return Err(bad(
                "This file does not contain the selected type of media.",
            ));
        }
    }
    let root = owned_dir(&s, &format!("incoming/{}", u.kind))?;
    let root_id = hash(&format!("incoming|{}", u.kind));
    // Reserve the chosen name in SQLite before linking. A retry after a crash reuses
    // that reservation. No original or existing incoming file is overwritten.
    if u.final_name.is_empty() {
        let stem = std::path::Path::new(&u.name)
            .file_stem()
            .unwrap()
            .to_string_lossy();
        let ext = std::path::Path::new(&u.name)
            .extension()
            .unwrap()
            .to_string_lossy();
        for n in 0..100000 {
            let candidate = if n == 0 {
                u.name.clone()
            } else {
                format!("{stem} ({n}).{ext}")
            };
            let reserved: i64 =
                s.db.lock()
                    .unwrap()
                    .query_row(
                        "SELECT COUNT(*) FROM uploads WHERE kind=?1 AND final_name=?2",
                        params![u.kind, candidate],
                        |r| r.get(0),
                    )
                    .map_err(bad)?;
            if !root.join(&candidate).exists() && reserved == 0 {
                u.final_name = candidate;
                break;
            }
        }
        if u.final_name.is_empty() {
            return Err(bad("Too many files share this name."));
        }
        u.item_id = hash(&format!("{root_id}|{}", u.final_name));
        s.db.lock()
            .unwrap()
            .execute(
                "UPDATE uploads SET final_name=?1,item_id=?2 WHERE id=?3",
                params![u.final_name, u.item_id, id],
            )
            .map_err(bad)?;
    }
    let target = root.join(&u.final_name);
    // Same filesystem, atomic no-replace link. On crash recovery a matching inode
    // is not portable to inspect, so compare the already reserved file's hash.
    match std::fs::hard_link(&p, &target) {
        Ok(()) => {}
        Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => {
            let t = target.clone();
            let expected = u.sha.clone();
            let matches = tokio::task::spawn_blocking(move || {
                let mut f = std::fs::File::open(t).ok()?;
                let mut h = Sha256::new();
                let mut b = [0u8; 65536];
                loop {
                    let n = f.read(&mut b).ok()?;
                    if n == 0 {
                        break;
                    }
                    h.update(&b[..n]);
                }
                Some(format!("{:x}", h.finalize()) == expected)
            })
            .await
            .map_err(bad)?
            .unwrap_or(false);
            if !matches {
                return Err(bad(
                    "A file appeared at the reserved destination. Add this file again.",
                ));
            }
        }
        Err(e) => return Err(bad(e)),
    }
    {
        let db = s.db.lock().unwrap();
        db.execute(
            "INSERT OR IGNORE INTO roots(id,path,kind) VALUES(?1,?2,?3)",
            params![root_id, root.to_string_lossy(), u.kind],
        )
        .map_err(bad)?;
        db.execute(
            "UPDATE uploads SET finished=1,updated=?1 WHERE id=?2",
            params![now(), id],
        )
        .map_err(bad)?;
    }
    let _ = std::fs::remove_file(p);
    u.finished = true;
    tokio::spawn(library::scan(s.clone()));
    reply(&s, &u)
}

// Only incomplete, private staging files expire. Completed incoming media is never
// part of this cleanup, and transfer receipts remain for idempotent retries.
pub async fn cleanup(s: &State) {
    let Ok(_guard) = s.transfers.try_lock() else {
        return;
    };
    let expired: Vec<String> = {
        let db = s.db.lock().unwrap();
        let Ok(mut q) = db.prepare("SELECT id FROM uploads WHERE finished=0 AND updated<?1") else {
            return;
        };
        q.query_map([now() - 7 * 86400], |r| r.get(0))
            .map(|rows| rows.filter_map(std::result::Result::ok).collect())
            .unwrap_or_default()
    };
    let Ok(dir) = owned_dir(s, "transfers") else {
        return;
    };
    for id in expired {
        if id.len() != 64 || !id.bytes().all(|c| c.is_ascii_hexdigit()) {
            continue;
        }
        let p = dir.join(format!("{id}.partial"));
        if let Ok(m) = std::fs::symlink_metadata(&p) {
            if !m.is_file() || m.file_type().is_symlink() {
                continue;
            }
            #[cfg(windows)]
            {
                use std::os::windows::fs::MetadataExt;
                if m.file_attributes() & 0x400 != 0 {
                    continue;
                }
            }
            if std::fs::remove_file(p).is_err() {
                continue;
            }
        }
        let _ =
            s.db.lock()
                .unwrap()
                .execute("DELETE FROM uploads WHERE id=?1", [id]);
    }
}
