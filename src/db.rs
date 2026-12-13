use rusqlite::{Connection, Result};
use serde::{Deserialize, Serialize};

pub fn initialize(db: &Connection) -> Result<()> {
    db.execute_batch("PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON;
    CREATE TABLE IF NOT EXISTS roots(id TEXT PRIMARY KEY,path TEXT NOT NULL UNIQUE,kind TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS items(id TEXT PRIMARY KEY,root_id TEXT NOT NULL,path TEXT NOT NULL UNIQUE,kind TEXT NOT NULL,title TEXT NOT NULL,series TEXT NOT NULL DEFAULT '',season INTEGER NOT NULL DEFAULT 0,episode INTEGER NOT NULL DEFAULT 0,artist TEXT NOT NULL DEFAULT '',album TEXT NOT NULL DEFAULT '',track INTEGER NOT NULL DEFAULT 0,duration REAL NOT NULL DEFAULT 0,container TEXT NOT NULL DEFAULT '',video TEXT NOT NULL DEFAULT '',audio TEXT NOT NULL DEFAULT '',width INTEGER NOT NULL DEFAULT 0,height INTEGER NOT NULL DEFAULT 0,bitrate INTEGER NOT NULL DEFAULT 0,details TEXT NOT NULL DEFAULT '{}',available INTEGER NOT NULL DEFAULT 1,added INTEGER NOT NULL,edited INTEGER NOT NULL DEFAULT 0,artwork TEXT NOT NULL DEFAULT '',description TEXT NOT NULL DEFAULT '',mtime INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE IF NOT EXISTS devices(id TEXT PRIMARY KEY,name TEXT NOT NULL,token_hash TEXT NOT NULL UNIQUE,created INTEGER NOT NULL,revoked INTEGER NOT NULL DEFAULT 0);
    CREATE TEMP TABLE IF NOT EXISTS owner_qr(
        slot INTEGER PRIMARY KEY CHECK(slot=1), ticket_hash TEXT, owner_code TEXT NOT NULL,
        expires INTEGER NOT NULL, request_id TEXT, name TEXT, poll_hash TEXT, existing_device TEXT,
        approved INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE IF NOT EXISTS invitations(code_hash TEXT PRIMARY KEY,expires INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS pending(id TEXT PRIMARY KEY,name TEXT NOT NULL,poll_hash TEXT NOT NULL,expires INTEGER NOT NULL,approved_token TEXT NOT NULL DEFAULT '',device_id TEXT NOT NULL DEFAULT '');
    CREATE TABLE IF NOT EXISTS progress(item_id TEXT PRIMARY KEY,position REAL NOT NULL,duration REAL NOT NULL,updated INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS playlists(id TEXT PRIMARY KEY,name TEXT NOT NULL,items TEXT NOT NULL DEFAULT '[]');
    CREATE TABLE IF NOT EXISTS uploads(id TEXT PRIMARY KEY,device TEXT NOT NULL,request TEXT NOT NULL,name TEXT NOT NULL,kind TEXT NOT NULL,size INTEGER NOT NULL,sha TEXT NOT NULL,final_name TEXT NOT NULL DEFAULT '',item_id TEXT NOT NULL DEFAULT '',finished INTEGER NOT NULL DEFAULT 0,updated INTEGER NOT NULL,UNIQUE(device,request));
    CREATE INDEX IF NOT EXISTS items_kind ON items(kind);
    CREATE INDEX IF NOT EXISTS items_series ON items(series,season,episode);
    ")?;
    Ok(())
}
#[derive(Clone, Serialize, Deserialize, Debug)]
pub struct Item {
    pub id: String,
    pub kind: String,
    pub title: String,
    pub series: String,
    pub season: i64,
    pub episode: i64,
    pub artist: String,
    pub album: String,
    pub track: i64,
    pub duration: f64,
    pub container: String,
    pub video: String,
    pub audio: String,
    pub width: i64,
    pub height: i64,
    pub bitrate: i64,
    pub available: bool,
    pub added: i64,
    pub artwork: bool,
    pub artwork_version: String,
    pub description: String,
    pub position: f64,
    pub updated: i64,
    #[serde(skip_serializing)]
    pub path: String,
    #[serde(skip_serializing)]
    pub root_id: String,
    pub streams: serde_json::Value,
}
const SELECT: &str = "SELECT i.id,i.kind,i.title,i.series,i.season,i.episode,i.artist,i.album,i.track,i.duration,i.container,i.video,i.audio,i.width,i.height,i.bitrate,i.available,i.added,i.artwork,i.description,COALESCE(p.position,0),COALESCE(p.updated,0),i.path,i.root_id,i.details FROM items i LEFT JOIN progress p ON p.item_id=i.id";
fn row(r: &rusqlite::Row) -> Result<Item> {
    let details: String = r.get(24)?;
    Ok(Item {
        id: r.get(0)?,
        kind: r.get(1)?,
        title: r.get(2)?,
        series: r.get(3)?,
        season: r.get(4)?,
        episode: r.get(5)?,
        artist: r.get(6)?,
        album: r.get(7)?,
        track: r.get(8)?,
        duration: r.get(9)?,
        container: r.get(10)?,
        video: r.get(11)?,
        audio: r.get(12)?,
        width: r.get(13)?,
        height: r.get(14)?,
        bitrate: r.get(15)?,
        available: r.get::<_, i64>(16)? != 0,
        added: r.get(17)?,
        artwork: !r.get::<_, String>(18)?.is_empty(),
        artwork_version: crate::config::hash(&r.get::<_, String>(18)?),
        description: r.get(19)?,
        position: r.get(20)?,
        updated: r.get(21)?,
        path: r.get(22)?,
        root_id: r.get(23)?,
        streams: serde_json::from_str(&details).unwrap_or_default(),
    })
}
pub fn list(db: &Connection) -> Result<Vec<Item>> {
    let mut s = db.prepare(&format!("{SELECT} ORDER BY i.title COLLATE NOCASE"))?;
    s.query_map([], row)?.collect()
}
pub fn item(db: &Connection, id: &str) -> Result<Item> {
    db.query_row(&format!("{SELECT} WHERE i.id=?1"), [id], row)
}
