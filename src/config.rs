use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::{path::PathBuf, sync::Arc};

pub const PORT: u16 = 43821;
pub fn now() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs() as i64
}
pub fn secret() -> String {
    let mut b = [0u8; 32];
    getrandom::fill(&mut b).expect("Windows random source");
    b.iter().map(|v| format!("{v:02x}")).collect()
}
pub fn hash(s: &str) -> String {
    use sha2::{Digest, Sha256};
    format!("{:x}", Sha256::digest(s.as_bytes()))
}
pub fn same(a: &str, b: &str) -> bool {
    use subtle::ConstantTimeEq;
    a.as_bytes().ct_eq(b.as_bytes()).into()
}
pub fn data_dir() -> PathBuf {
    std::env::var_os("CRATE_MEDIA_DATA")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            PathBuf::from(std::env::var_os("PROGRAMDATA").unwrap_or_else(|| ".".into()))
                .join("Crate media")
        })
}

#[derive(Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    pub public_url: String,
    pub duckdns_name: String,
    pub duckdns_token: String,
    pub ffmpeg: String,
    pub ffprobe: String,
    pub caddy: String,
    pub cache_limit_mb: u64,
}
impl Config {
    pub fn load(dir: &std::path::Path) -> Result<Self> {
        let p = dir.join("settings.json");
        if p.exists() {
            Ok(serde_json::from_slice(&std::fs::read(p)?)?)
        } else {
            Ok(Self {
                ffmpeg: "ffmpeg".into(),
                ffprobe: "ffprobe".into(),
                cache_limit_mb: 2048,
                ..Default::default()
            })
        }
    }
    pub fn save(&self, dir: &std::path::Path) -> Result<()> {
        let temp = dir.join("settings.new");
        std::fs::write(&temp, serde_json::to_vec_pretty(self)?)?;
        std::fs::rename(temp, dir.join("settings.json"))
            .context("Could not save server settings")?;
        Ok(())
    }
    pub fn safe(&self) -> serde_json::Value {
        serde_json::json!({"public_url":self.public_url,"duckdns_name":self.duckdns_name,"has_duckdns_token":!self.duckdns_token.is_empty(),"ffmpeg":self.ffmpeg,"ffprobe":self.ffprobe,"caddy":self.caddy,"cache_limit_mb":self.cache_limit_mb})
    }
}

#[derive(Clone)]
pub struct State {
    pub dir: Arc<PathBuf>,
    pub db: Arc<std::sync::Mutex<rusqlite::Connection>>,
    pub config: Arc<tokio::sync::RwLock<Config>>,
    pub owner: Arc<String>,
    pub scanning: Arc<std::sync::atomic::AtomicBool>,
    pub sessions:
        Arc<tokio::sync::Mutex<std::collections::HashMap<String, crate::playback::Session>>>,
    pub conversions: Arc<tokio::sync::Semaphore>,
    pub transfers: Arc<tokio::sync::Mutex<()>>,
    pub rate: Arc<std::sync::Mutex<std::collections::HashMap<String, (i64, u32)>>>,
}
impl State {
    pub fn open() -> Result<Self> {
        let dir = data_dir();
        std::fs::create_dir_all(&dir)?;
        for name in ["artwork", "cache"] {
            std::fs::create_dir_all(dir.join(name))?;
        }
        let key = dir.join("owner.key");
        let owner = if key.exists() {
            std::fs::read_to_string(key)?
        } else {
            let s = secret();
            std::fs::write(key, &s)?;
            s
        };
        let db = rusqlite::Connection::open(dir.join("library.sqlite"))?;
        crate::db::initialize(&db)?;
        Ok(Self {
            config: Arc::new(tokio::sync::RwLock::new(Config::load(&dir)?)),
            dir: Arc::new(dir),
            db: Arc::new(std::sync::Mutex::new(db)),
            owner: Arc::new(owner.trim().to_owned()),
            scanning: Arc::new(false.into()),
            sessions: Arc::new(Default::default()),
            conversions: Arc::new(tokio::sync::Semaphore::new(2)),
            rate: Arc::new(Default::default()),
            transfers: Arc::new(tokio::sync::Mutex::new(())),
        })
    }
}
