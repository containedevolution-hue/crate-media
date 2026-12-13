use crate::{
    config::{State, hash, now},
    db::Item,
};
use anyhow::{Result, anyhow};
use serde_json::{Value, json};
use std::{
    collections::HashSet,
    path::{Path, PathBuf},
    sync::atomic::Ordering,
};

pub fn validated(state: &State, item: &Item) -> Result<PathBuf> {
    let root: String = state.db.lock().unwrap().query_row(
        "SELECT path FROM roots WHERE id=?1",
        [&item.root_id],
        |r| r.get(0),
    )?;
    let root =
        std::fs::canonicalize(root).map_err(|_| anyhow!("The library drive is unavailable."))?;
    let file = std::fs::canonicalize(&item.path)
        .map_err(|_| anyhow!("This file is unavailable. Reconnect its drive."))?;
    if !file.starts_with(&root) || !file.is_file() {
        return Err(anyhow!("This file is outside its selected library folder."));
    }
    Ok(file)
}

pub async fn scan(state: State) {
    if state.scanning.swap(true, Ordering::SeqCst) {
        return;
    }
    let roots: Vec<(String, String, String)> = {
        let db = state.db.lock().unwrap();
        let mut q = db.prepare("SELECT id,path,kind FROM roots").unwrap();
        q.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))
            .unwrap()
            .filter_map(Result::ok)
            .collect()
    };
    let config = state.config.read().await.clone();
    let episode_re =
        regex::Regex::new(r"(?i)(?:s(\d{1,2})[ ._-]*e(\d{1,3})|(\d{1,2})x(\d{1,3}))").unwrap();
    for (root_id, path, kind) in roots {
        let Ok(root) = std::fs::canonicalize(&path) else {
            let _ = state
                .db
                .lock()
                .unwrap()
                .execute("UPDATE items SET available=0 WHERE root_id=?1", [&root_id]);
            continue;
        };
        let mut dirs = vec![root.clone()];
        let mut visited = HashSet::new();
        let mut found = HashSet::new();
        while let Some(dir) = dirs.pop() {
            let Ok(real) = std::fs::canonicalize(&dir) else {
                continue;
            };
            if !real.starts_with(&root) || !visited.insert(real) {
                continue;
            }
            let Ok(entries) = std::fs::read_dir(&dir) else {
                continue;
            };
            for entry in entries.flatten() {
                let file = entry.path();
                let Ok(real) = std::fs::canonicalize(&file) else {
                    continue;
                };
                if !real.starts_with(&root) {
                    continue;
                }
                if real.is_dir() {
                    dirs.push(real);
                    continue;
                }
                let ext = file
                    .extension()
                    .and_then(|s| s.to_str())
                    .unwrap_or("")
                    .to_lowercase();
                let supported = if kind == "games" {
                    ["gb", "gbc"].contains(&ext.as_str())
                } else if kind == "music" {
                    [
                        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wma", "aiff", "alac",
                    ]
                    .contains(&ext.as_str())
                } else {
                    [
                        "mkv", "mp4", "m4v", "avi", "mov", "webm", "mpg", "mpeg", "ts", "m2ts",
                        "vob", "wmv",
                    ]
                    .contains(&ext.as_str())
                };
                if !supported {
                    continue;
                }
                let relative = real
                    .strip_prefix(&root)
                    .unwrap_or(&real)
                    .to_string_lossy()
                    .to_string();
                let id = hash(&format!("{root_id}|{relative}"));
                found.insert(id.clone());
                let mtime = std::fs::metadata(&real)
                    .ok()
                    .and_then(|m| m.modified().ok())
                    .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                    .map(|d| d.as_secs() as i64)
                    .unwrap_or(0);
                let old: Option<(i64, f64)> = state
                    .db
                    .lock()
                    .unwrap()
                    .query_row("SELECT mtime,duration FROM items WHERE id=?1", [&id], |r| {
                        Ok((r.get(0)?, r.get(1)?))
                    })
                    .ok();
                if old.is_some_and(|(t, d)| t == mtime && (d > 0.0 || kind == "games")) {
                    let _ = state
                        .db
                        .lock()
                        .unwrap()
                        .execute("UPDATE items SET available=1 WHERE id=?1", [&id]);
                    continue;
                }
                if kind == "games" {
                    if crate::games::validate(&real).is_err() {
                        continue;
                    }
                    let title = real
                        .file_stem()
                        .unwrap_or_default()
                        .to_string_lossy()
                        .replace('_', " ");
                    let system = if ext == "gbc" {
                        "Game Boy Color"
                    } else {
                        "Game Boy"
                    };
                    state.db.lock().unwrap().execute("INSERT INTO items(id,root_id,path,kind,title,container,width,height,details,available,added,mtime) VALUES(?1,?2,?3,'games',?4,?5,160,144,?6,1,?7,?8) ON CONFLICT(path) DO UPDATE SET available=1,container=excluded.container,mtime=excluded.mtime",rusqlite::params![id,root_id,real.to_string_lossy(),title,ext,json!({"system":system,"audio":[],"subtitles":[]}).to_string(),now(),mtime]).ok();
                    continue;
                }
                let probe=tokio::process::Command::new(&config.ffprobe).args(["-v","error","-show_entries","format=duration,format_name,bit_rate:format_tags=title,artist,album,track:stream=index,codec_name,codec_type,width,height:stream_tags=language,title","-of","json"]).arg(&real).kill_on_drop(true).output();
                let output = tokio::time::timeout(std::time::Duration::from_secs(25), probe).await;
                let info: Value = match output {
                    Ok(Ok(o)) if o.status.success() => {
                        serde_json::from_slice(&o.stdout).unwrap_or_default()
                    }
                    _ => continue,
                };
                let format = &info["format"];
                let tags = &format["tags"];
                let streams = info["streams"].as_array().cloned().unwrap_or_default();
                let video = streams.iter().find(|s| s["codec_type"] == "video");
                let audio = streams.iter().find(|s| s["codec_type"] == "audio");
                let stem = real
                    .file_stem()
                    .unwrap_or_default()
                    .to_string_lossy()
                    .replace(['.', '_'], " ");
                let title = tags["title"].as_str().unwrap_or(&stem).to_owned();
                let artist = tags["artist"]
                    .as_str()
                    .unwrap_or("Unknown artist")
                    .to_owned();
                let album = tags["album"]
                    .as_str()
                    .map(str::to_owned)
                    .unwrap_or_else(|| {
                        real.parent()
                            .and_then(|p| p.file_name())
                            .unwrap_or_default()
                            .to_string_lossy()
                            .to_string()
                    });
                let mut season = 0;
                let mut episode = 0;
                let mut series = String::new();
                if kind == "tv" {
                    if let Some(c) = episode_re.captures(&stem) {
                        season = c
                            .get(1)
                            .or_else(|| c.get(3))
                            .and_then(|s| s.as_str().parse().ok())
                            .unwrap_or(0);
                        episode = c
                            .get(2)
                            .or_else(|| c.get(4))
                            .and_then(|s| s.as_str().parse().ok())
                            .unwrap_or(0);
                    }
                    let components: Vec<_> = Path::new(&relative).components().collect();
                    series = if components.len() > 1 {
                        components[0].as_os_str().to_string_lossy().into_owned()
                    } else {
                        episode_re
                            .split(&stem)
                            .next()
                            .unwrap_or(&stem)
                            .trim_matches([' ', '-'])
                            .to_owned()
                    };
                    if series.is_empty() {
                        series = "Ungrouped shows".into()
                    }
                }
                let duration = format["duration"]
                    .as_str()
                    .and_then(|s| s.parse::<f64>().ok())
                    .filter(|v| v.is_finite())
                    .unwrap_or(0.0);
                let track = tags["track"]
                    .as_str()
                    .and_then(|s| s.split('/').next())
                    .and_then(|s| s.parse::<i64>().ok())
                    .unwrap_or(0);
                let container = format["format_name"].as_str().unwrap_or(&ext);
                let v = video.and_then(|s| s["codec_name"].as_str()).unwrap_or("");
                let a = audio.and_then(|s| s["codec_name"].as_str()).unwrap_or("");
                let w = video.and_then(|s| s["width"].as_i64()).unwrap_or(0);
                let h = video.and_then(|s| s["height"].as_i64()).unwrap_or(0);
                let bitrate = format["bit_rate"]
                    .as_str()
                    .and_then(|s| s.parse::<i64>().ok())
                    .unwrap_or(0);
                let detail=json!({"audio":streams.iter().filter(|s|s["codec_type"]=="audio").collect::<Vec<_>>(),"subtitles":streams.iter().filter(|s|s["codec_type"]=="subtitle").collect::<Vec<_>>()}).to_string();
                let sql = "INSERT INTO items(id,root_id,path,kind,title,series,season,episode,artist,album,track,duration,container,video,audio,width,height,bitrate,details,available,added,mtime) VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19,1,?20,?21) ON CONFLICT(path) DO UPDATE SET duration=excluded.duration,container=excluded.container,video=excluded.video,audio=excluded.audio,width=excluded.width,height=excluded.height,bitrate=excluded.bitrate,details=excluded.details,available=1,mtime=excluded.mtime";
                let _ = state.db.lock().unwrap().execute(
                    sql,
                    rusqlite::params![
                        id,
                        root_id,
                        real.to_string_lossy(),
                        kind,
                        title,
                        series,
                        season,
                        episode,
                        artist,
                        album,
                        track,
                        duration,
                        container,
                        v,
                        a,
                        w,
                        h,
                        bitrate,
                        detail,
                        now(),
                        mtime
                    ],
                );
                let no_art = state
                    .db
                    .lock()
                    .unwrap()
                    .query_row("SELECT artwork FROM items WHERE id=?1", [&id], |r| {
                        r.get::<_, String>(0)
                    })
                    .map(|s| s.is_empty())
                    .unwrap_or(false);
                if no_art {
                    if let Some(dir) = real.parent() {
                        for name in [
                            "poster.jpg",
                            "cover.jpg",
                            "folder.jpg",
                            "poster.png",
                            "cover.png",
                            "folder.png",
                            "cover.webp",
                        ] {
                            let art = dir.join(name);
                            if let Ok(art) = std::fs::canonicalize(art) {
                                if art.starts_with(&root) {
                                    if let Ok(bytes) = std::fs::read(&art) {
                                        if let Ok(ext) = image_type(&bytes) {
                                            let dest = format!("{id}.{ext}");
                                            if std::fs::write(
                                                state.dir.join("artwork").join(&dest),
                                                bytes,
                                            )
                                            .is_ok()
                                            {
                                                let _ = state.db.lock().unwrap().execute(
                                                    "UPDATE items SET artwork=?1 WHERE id=?2",
                                                    rusqlite::params![dest, id],
                                                );
                                                break;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        let ids: Vec<String> = {
            let db = state.db.lock().unwrap();
            let mut s = db.prepare("SELECT id FROM items WHERE root_id=?1").unwrap();
            s.query_map([&root_id], |r| r.get(0))
                .unwrap()
                .filter_map(Result::ok)
                .collect()
        };
        for id in ids {
            if !found.contains(&id) {
                let _ = state
                    .db
                    .lock()
                    .unwrap()
                    .execute("UPDATE items SET available=0 WHERE id=?1", [id]);
            }
        }
    }
    state.scanning.store(false, Ordering::SeqCst);
}

pub fn image_type(bytes: &[u8]) -> Result<&'static str> {
    if bytes.len() > 8 * 1024 * 1024 {
        return Err(anyhow!("Use an image smaller than 8 MB."));
    }
    if bytes.starts_with(&[0xff, 0xd8, 0xff]) {
        Ok("jpg")
    } else if bytes.starts_with(b"\x89PNG\r\n\x1a\n") {
        Ok("png")
    } else if bytes.len() > 12 && &bytes[..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        Ok("webp")
    } else {
        Err(anyhow!("Choose a JPEG, PNG or WebP image."))
    }
}
