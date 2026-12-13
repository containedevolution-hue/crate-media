use crate::{
    config::{PORT, State, hash, now, same, secret},
    db, library, playback,
};
use axum::{
    Json, Router,
    body::Bytes,
    extract::{DefaultBodyLimit, Path, Query, State as S},
    http::{HeaderMap, StatusCode, header},
    response::{IntoResponse, Response},
    routing::{delete, get, post, put},
};
use serde::Deserialize;
use serde_json::{Value, json};
use std::{collections::HashMap, path::PathBuf};
type ApiResult = Result<Response, ApiError>;
pub struct ApiError(pub StatusCode, pub String);
impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        (self.0, Json(json!({"error":self.1}))).into_response()
    }
}
fn bad(e: impl std::fmt::Display) -> ApiError {
    ApiError(StatusCode::BAD_REQUEST, e.to_string())
}
fn unauthorized() -> ApiError {
    ApiError(
        StatusCode::UNAUTHORIZED,
        "Pair this device with your home computer.".into(),
    )
}
fn cookie(headers: &HeaderMap, name: &str) -> Option<String> {
    headers
        .get(header::COOKIE)?
        .to_str()
        .ok()?
        .split(';')
        .find_map(|s| {
            s.trim()
                .split_once('=')
                .filter(|(k, _)| *k == name)
                .map(|(_, v)| v.to_owned())
        })
}
pub fn local(headers: &HeaderMap) -> bool {
    headers
        .get(header::HOST)
        .and_then(|h| h.to_str().ok())
        .is_some_and(|h| h == format!("127.0.0.1:{PORT}") || h == format!("localhost:{PORT}"))
        && !headers.contains_key("x-forwarded-for")
}
fn local_origin(headers: &HeaderMap) -> bool {
    headers
        .get(header::ORIGIN)
        .and_then(|h| h.to_str().ok())
        .is_some_and(|h| {
            h == format!("http://127.0.0.1:{PORT}") || h == format!("http://localhost:{PORT}")
        })
}
fn owner(state: &State, headers: &HeaderMap) -> Result<(), ApiError> {
    if !local(headers) {
        return Err(ApiError(
            StatusCode::FORBIDDEN,
            "Server administration is available on the home computer only.".into(),
        ));
    }
    let value = headers
        .get("x-crate-owner")
        .and_then(|h| h.to_str().ok())
        .map(str::to_owned)
        .or_else(|| cookie(headers, "crate_owner"))
        .unwrap_or_default();
    if !same(&value, &state.owner) {
        return Err(unauthorized());
    }
    Ok(())
}
fn write_owner(state: &State, headers: &HeaderMap) -> Result<(), ApiError> {
    owner(state, headers)?;
    if !local_origin(headers) && !headers.contains_key("x-crate-owner") {
        return Err(ApiError(
            StatusCode::FORBIDDEN,
            "Open the local management page.".into(),
        ));
    }
    Ok(())
}
pub fn auth(state: &State, headers: &HeaderMap) -> Result<String, ApiError> {
    if owner(state, headers).is_ok() {
        return Ok("owner".into());
    }
    let value = headers
        .get(header::AUTHORIZATION)
        .and_then(|h| h.to_str().ok())
        .and_then(|h| h.strip_prefix("Bearer "))
        .map(str::to_owned)
        .or_else(|| cookie(headers, "crate_device"))
        .ok_or_else(unauthorized)?;
    state
        .db
        .lock()
        .unwrap()
        .query_row(
            "SELECT id FROM devices WHERE token_hash=?1 AND revoked=0",
            [hash(&value)],
            |r| r.get(0),
        )
        .map_err(|_| unauthorized())
}
fn limited(state: &State, key: &str, max: u32, seconds: i64) -> Result<(), ApiError> {
    let mut rate = state.rate.lock().unwrap();
    rate.retain(|_, (t, _)| now() - *t < 600);
    let e = rate.entry(key.into()).or_insert((now(), 0));
    if now() - e.0 > seconds {
        *e = (now(), 0)
    }
    if e.1 >= max {
        return Err(ApiError(
            StatusCode::TOO_MANY_REQUESTS,
            "Wait a moment before trying again.".into(),
        ));
    }
    e.1 += 1;
    Ok(())
}
fn text<'a>(v: &'a Value, key: &str, max: usize) -> Result<&'a str, ApiError> {
    let s = v[key].as_str().unwrap_or("").trim();
    if s.len() > max {
        return Err(bad("That value is too long."));
    }
    Ok(s)
}

pub fn router(state: State) -> Router {
    Router::new()
        .merge(crate::transfers::routes())
        .route("/api/v1/status", get(status))
        .route("/api/v1/admin/unlock", post(unlock))
        .route("/api/v1/admin/sessions", post(desktop_sessions))
        .route("/api/v1/admin/status", get(admin_status))
        .route("/api/v1/admin/directories", get(directories))
        .route("/api/v1/admin/roots", get(roots).post(add_root))
        .route("/api/v1/admin/roots/{id}", delete(remove_root))
        .route("/api/v1/admin/scan", post(scan))
        .route("/api/v1/admin/settings", get(settings).put(save_settings))
        .route("/api/v1/admin/owner-invitation", post(owner_invitation))
        .route("/api/v1/admin/pending/{id}/approve-owner", post(approve_owner))
        .route("/api/v1/pairing/owner-request", post(owner_request))
        .route("/api/v1/admin/invitations", post(invitation))
        .route("/api/v1/admin/pending", get(pending))
        .route("/api/v1/admin/pending/{id}/approve", post(approve))
        .route("/api/v1/admin/pending/{id}", delete(reject))
        .route("/api/v1/admin/devices", get(devices))
        .route("/api/v1/admin/devices/{id}", delete(revoke))
        .route("/api/v1/pairing/request", post(pair_request))
        .route("/api/v1/pairing/claim", post(pair_claim))
        .route("/api/v1/library", get(list))
        .route(
            "/api/v1/items/{id}",
            get(item).put(edit).delete(remove_item),
        )
        .route("/api/v1/items/{id}/artwork", get(artwork).put(save_artwork))
        .route("/api/v1/playlists", get(playlists).post(save_playlist))
        .route("/api/v1/playlists/{id}", delete(remove_playlist))
        .route("/api/v1/playback", post(start))
        .route("/api/v1/playback/{id}", delete(stop))
        .route("/api/v1/playback/{id}/{name}", get(stream))
        .route("/api/v1/progress", put(progress))
        .route("/", get(index))
        .route("/{*path}", get(asset))
        .layer(DefaultBodyLimit::max(10 * 1024 * 1024))
        .layer(axum::middleware::from_fn_with_state(state.clone(), guard))
        .with_state(state)
}
async fn guard(
    S(state): S<State>,
    request: axum::extract::Request,
    next: axum::middleware::Next,
) -> Response {
    let pairing = request.uri().path().starts_with("/api/v1/pairing/")
        || matches!(request.uri().path(), "/api/v1/admin/owner-invitation" | "/api/v1/admin/invitations");
    let game_page = request.uri().path() == "/games/index.html";
    let headers = request.headers();
    let host = headers
        .get(header::HOST)
        .and_then(|h| h.to_str().ok())
        .unwrap_or("");
    let config = state.config.read().await;
    let public = url::Url::parse(&config.public_url)
        .ok()
        .and_then(|u| u.host_str().map(str::to_owned));
    let allowed = local(headers)
        || public
            .as_deref()
            .is_some_and(|h| host == h || host == format!("{h}:443"));
    let origin = headers.get(header::ORIGIN).and_then(|h| h.to_str().ok());
    if !allowed || origin.is_some_and(|o| !local_origin(headers) && o != config.public_url) {
        return (
            StatusCode::FORBIDDEN,
            Json(json!({"error":"Use this server's configured address."})),
        )
            .into_response();
    }
    if headers.contains_key("x-forwarded-for")
        && headers
            .get("x-forwarded-proto")
            .and_then(|h| h.to_str().ok())
            != Some("https")
    {
        return StatusCode::FORBIDDEN.into_response();
    }
    drop(config);
    let mut response = next.run(request).await;
    let h = response.headers_mut();
    if pairing { h.insert(header::CACHE_CONTROL, "no-store".parse().unwrap()); }
    h.insert("x-content-type-options", "nosniff".parse().unwrap());
    h.insert("referrer-policy", "no-referrer".parse().unwrap());
    h.insert("x-frame-options", if game_page { "SAMEORIGIN" } else { "DENY" }.parse().unwrap());
    h.insert("content-security-policy","default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data:; media-src 'self' blob:; connect-src 'self'; worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'".parse().unwrap());
    if game_page { h.insert("content-security-policy", "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'; media-src 'self' blob:; frame-ancestors 'self'; base-uri 'none'; object-src 'none'".parse().unwrap()); }
    response
}
async fn status() -> Json<Value> {
    Json(json!({"name":"Crate media","version":env!("CARGO_PKG_VERSION")}))
}
async fn unlock(S(state): S<State>, headers: HeaderMap, Json(body): Json<Value>) -> ApiResult {
    if !local(&headers) || !local_origin(&headers) {
        return Err(unauthorized());
    }
    limited(&state, "owner-unlock", 10, 60)?;
    if !same(body["key"].as_str().unwrap_or(""), &state.owner) {
        return Err(unauthorized());
    }
    Ok((
        [(
            header::SET_COOKIE,
            format!(
                "crate_owner={}; Path=/; HttpOnly; SameSite=Strict",
                state.owner
            ),
        )],
        Json(json!({"ok":true})),
    )
        .into_response())
}
async fn desktop_sessions(S(state): S<State>, headers: HeaderMap, body: Bytes) -> ApiResult {
    write_owner(&state, &headers)?;
    if !local_origin(&headers) || body.len() > 262144 {
        return Err(bad("Use the local Crate media window."));
    }
    let unavailable = || ApiError(
        StatusCode::SERVICE_UNAVAILABLE,
        "Sessions is unavailable. Check that the background collector is installed and running.".into(),
    );
    // Bind the local handoff to this request without forwarding the owner cookie.
    let stamp = now();
    let payload = std::str::from_utf8(&body).map_err(bad)?;
    let resets_pairing = serde_json::from_str::<Value>(payload).ok()
        .is_some_and(|v| matches!(v["op"].as_str(), Some("issue" | "revoke")));
    let proof = hash(&format!("sessions:{}:{stamp}:{}", state.owner, hash(payload)));
    let response = reqwest::Client::builder()
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(std::time::Duration::from_secs(55))
        .build()
        .map_err(|_| unavailable())?
        .post("http://127.0.0.1:43822/desktop")
        .header("x-crate-time", stamp.to_string())
        .header("x-crate-proof", proof)
        .header(header::CONTENT_TYPE, "application/json")
        .body(body)
        .send()
        .await
        .map_err(|_| unavailable())?;
    if response.status() == StatusCode::NOT_FOUND {
        return Err(unavailable());
    }
    let status = response.status();
    let bytes = response.bytes().await.map_err(|_| unavailable())?;
    if status.is_success() && resets_pairing {
        state.db.lock().unwrap().execute("DELETE FROM owner_qr", []).map_err(bad)?;
    }
    Ok((status, [(header::CACHE_CONTROL, "no-store"), (header::CONTENT_TYPE, "application/json")], bytes).into_response())
}

async fn admin_status(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    owner(&state, &headers)?;
    let config = state.config.read().await;
    let network = std::fs::read(state.dir.join("network-status.json"))
        .ok()
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok());
    Ok(Json(json!({"scanning":state.scanning.load(std::sync::atomic::Ordering::SeqCst),"settings":config.safe(),"network":network,"data_directory":state.dir.to_string_lossy(),"version":env!("CARGO_PKG_VERSION")})).into_response())
}
async fn directories(
    S(state): S<State>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> ApiResult {
    owner(&state, &headers)?;
    let path = q.get("path").filter(|p| !p.is_empty());
    if path.is_none() {
        let drives: Vec<_> = ('C'..='Z')
            .map(|d| format!("{d}:\\"))
            .filter(|p| std::path::Path::new(p).is_dir())
            .map(|p| json!({"name":p,"path":p}))
            .collect();
        return Ok(Json(json!({"path":"","parent":"","directories":drives})).into_response());
    }
    let path = std::fs::canonicalize(path.unwrap())
        .map_err(|_| bad("This folder is unavailable or access is denied."))?;
    let entries = std::fs::read_dir(&path)
        .map_err(|_| bad("Windows has not granted access to this folder."))?;
    let mut dirs: Vec<_> = entries
        .flatten()
        .filter(|e| e.path().is_dir())
        .map(|e| json!({"name":e.file_name().to_string_lossy(),"path":e.path().to_string_lossy()}))
        .collect();
    dirs.sort_by_key(|d| d["name"].as_str().unwrap_or("").to_lowercase());
    Ok(Json(json!({"path":path.to_string_lossy(),"parent":path.parent().map(|p|p.to_string_lossy().to_string()).unwrap_or_default(),"directories":dirs})).into_response())
}
async fn roots(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    owner(&state, &headers)?;
    let db = state.db.lock().unwrap();
    let mut q = db.prepare("SELECT id,path,kind FROM roots").map_err(bad)?;
    let roots:Vec<Value>=q.query_map([],|r|Ok(json!({"id":r.get::<_,String>(0)?,"path":r.get::<_,String>(1)?,"kind":r.get::<_,String>(2)?}))).map_err(bad)?.filter_map(Result::ok).collect();
    Ok(Json(roots).into_response())
}
async fn add_root(S(state): S<State>, headers: HeaderMap, Json(body): Json<Value>) -> ApiResult {
    write_owner(&state, &headers)?;
    let kind = text(&body, "kind", 20)?;
    if !["movies", "tv", "music", "games"].contains(&kind) {
        return Err(bad("Choose Movies, TV Shows, Music or Games."));
    }
    let path = std::fs::canonicalize(text(&body, "path", 32768)?)
        .map_err(|_| bad("Choose an existing folder on this computer."))?;
    if !path.is_dir() {
        return Err(bad("Choose a folder."));
    }
    let data = std::fs::canonicalize(&*state.dir).map_err(bad)?;
    if data.starts_with(&path) || path.starts_with(&data) {
        return Err(bad(
            "Choose a media folder separate from Crate media's own data.",
        ));
    }
    let path = path.to_string_lossy().to_string();
    let id = hash(&path);
    state.db.lock().unwrap().execute("INSERT INTO roots(id,path,kind) VALUES(?1,?2,?3) ON CONFLICT(path) DO UPDATE SET kind=excluded.kind",rusqlite::params![id,path,kind]).map_err(bad)?;
    tokio::spawn(library::scan(state.clone()));
    Ok(Json(json!({"id":id})).into_response())
}
async fn remove_root(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    write_owner(&state, &headers)?;
    let db = state.db.lock().unwrap();
    db.execute("DELETE FROM roots WHERE id=?1", [&id])
        .map_err(bad)?;
    db.execute("UPDATE items SET available=0 WHERE root_id=?1", [id])
        .map_err(bad)?;
    Ok(Json(json!({"ok":true})).into_response())
}
async fn scan(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    write_owner(&state, &headers)?;
    tokio::spawn(library::scan(state));
    Ok(Json(json!({"ok":true})).into_response())
}
async fn settings(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    owner(&state, &headers)?;
    Ok(Json(state.config.read().await.safe()).into_response())
}
async fn save_settings(
    S(state): S<State>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> ApiResult {
    write_owner(&state, &headers)?;
    let mut next = state.config.read().await.clone();
    let name = text(&body, "duckdns_name", 63)?.to_lowercase();
    if !name.is_empty()
        && !regex::Regex::new(r"^[a-z0-9][a-z0-9-]{0,61}[a-z0-9]$")
            .unwrap()
            .is_match(&name)
    {
        return Err(bad("Enter the DuckDNS name without .duckdns.org."));
    }
    let public = text(&body, "public_url", 250)?
        .trim_end_matches('/')
        .to_owned();
    if !public.is_empty() {
        let url = url::Url::parse(&public).map_err(|_| bad("Enter an https:// address."))?;
        if url.scheme() != "https"
            || url.host_str().is_none()
            || url.username() != ""
            || url.password().is_some()
            || url.query().is_some()
            || url.fragment().is_some()
            || url.path() != "/"
            || url.port().is_some()
        {
            return Err(bad(
                "Use an HTTPS hostname without a path, password or custom port.",
            ));
        }
    }
    next.public_url = public;
    next.duckdns_name = name;
    if body["clear_duckdns_token"] == true {
        next.duckdns_token.clear()
    } else {
        let token = text(&body, "duckdns_token", 200)?;
        if !token.is_empty() {
            next.duckdns_token = token.into()
        }
    }
    for key in ["ffmpeg", "ffprobe", "caddy"] {
        if let Some(value) = body[key].as_str() {
            if value.len() > 32768 {
                return Err(bad("Path too long."));
            }
            match key {
                "ffmpeg" => next.ffmpeg = value.trim().into(),
                "ffprobe" => next.ffprobe = value.trim().into(),
                _ => next.caddy = value.trim().into(),
            }
        }
    }
    next.cache_limit_mb = body["cache_limit_mb"]
        .as_u64()
        .unwrap_or(next.cache_limit_mb)
        .clamp(256, 16384);
    next.save(&state.dir).map_err(bad)?;
    *state.config.write().await = next;
    Ok(Json(
        json!({"ok":true,"message":"Settings saved. The secure listener updates automatically."}),
    )
    .into_response())
}
// Only the local Windows owner can create an owner invitation. Never put the
// companion's redeemable code in the QR image or expose it before approval.
async fn owner_invitation(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    let url = state.config.read().await.public_url.clone();
    write_owner(&state, &headers)?;
    if !url.starts_with("https://") || !state.dir.join("listening-inbox.enabled").is_file() {
        return Err(bad("Set the secure address and enable Sessions before pairing an owner."));
    }
    let response = desktop_sessions(S(state.clone()), headers, Bytes::from_static(br#"{"op":"issue"}"#)).await?;
    let bytes = axum::body::to_bytes(response.into_body(), 4096).await.map_err(bad)?;
    let result: Value = serde_json::from_slice(&bytes).map_err(bad)?;
    let expires = result["expires"].as_i64().unwrap_or_default().min(now() + 300);
    if result["enabled"] != true || expires <= now() {
        return Err(bad("Enable Sessions on this computer before pairing an owner."));
    }
    let ticket = secret();
    let code = text(&result, "code", 24)?;
    state.db.lock().unwrap().execute(
        "INSERT OR REPLACE INTO owner_qr(slot,ticket_hash,owner_code,expires) VALUES(1,?1,?2,?3)",
        rusqlite::params![hash(&ticket), code, expires],
    ).map_err(bad)?;
    Ok(Json(json!({"ticket":ticket,"public_url":url,"expires_in":expires-now()})).into_response())
}

async fn owner_request(S(state): S<State>, headers: HeaderMap, Json(body): Json<Value>) -> ApiResult {
    limited(&state, "pairing", 20, 60)?;
    let ticket = text(&body, "ticket", 64)?;
    let name = text(&body, "name", 80)?;
    if name.is_empty() { return Err(bad("Give this device a name.")); }
    let existing = if headers.contains_key(header::AUTHORIZATION) {
        Some(auth(&state, &headers)?)
    } else { None };
    let id = format!("{}-owner", &secret()[..56]);
    let poll = secret();
    let changed = state.db.lock().unwrap().execute(
        "UPDATE owner_qr SET ticket_hash=NULL,request_id=?1,poll_hash=?2,name=?3,existing_device=?4
         WHERE ticket_hash=?5 AND expires>?6",
        rusqlite::params![id,hash(&poll),name,existing,hash(ticket),now()],
    ).map_err(bad)?;
    if changed != 1 { return Err(bad("Create a fresh Owner QR code on Windows.")); }
    Ok(Json(json!({"id":id,"poll":poll,"verification":&id[..6]})).into_response())
}

async fn approve_owner(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    write_owner(&state, &headers)?;
    let changed = state.db.lock().unwrap().execute(
        "UPDATE owner_qr SET approved=1 WHERE request_id=?1 AND approved=0 AND expires>?2",
        rusqlite::params![id,now()],
    ).map_err(bad)?;
    if changed != 1 { return Err(bad("This owner request has expired.")); }
    Ok(Json(json!({"ok":true})).into_response())
}

fn claim_owner(db: &mut rusqlite::Connection, id: &str, poll: &str) -> ApiResult {
    let tx = db.transaction().map_err(bad)?;
    let (approved, name, existing, code): (bool,String,Option<String>,String) = tx.query_row(
        "SELECT approved,name,existing_device,owner_code FROM owner_qr
         WHERE request_id=?1 AND poll_hash=?2 AND expires>?3",
        rusqlite::params![id,hash(poll),now()],
        |row| Ok((row.get(0)?,row.get(1)?,row.get(2)?,row.get(3)?)),
    ).map_err(|_| bad("Owner pairing expired or was declined."))?;
    if !approved { return Ok(Json(json!({"pending":true})).into_response()); }
    let mut result = json!({"owner_code":code});
    if let Some(device) = existing {
        tx.query_row("SELECT 1 FROM devices WHERE id=?1 AND revoked=0", [device], |_| Ok(()))
            .map_err(|_| unauthorized())?;
    } else {
        let token = secret();
        tx.execute("INSERT INTO devices(id,name,token_hash,created) VALUES(?1,?2,?3,?4)",
            rusqlite::params![secret(), name, hash(&token), now()]).map_err(bad)?;
        result["token"] = json!(token);
    }
    tx.execute("DELETE FROM owner_qr WHERE request_id=?1", [id]).map_err(bad)?;
    tx.commit().map_err(bad)?;
    Ok(Json(result).into_response())
}

async fn invitation(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    write_owner(&state, &headers)?;
    // One uniformly random letter for each four bits, without digits or I, L, O.
    let mut bytes = [0u8; 10];
    getrandom::fill(&mut bytes).expect("Windows random source");
    let code: String = bytes.iter().map(|b| b"acdefhjkmnprtwxy"[(b & 15) as usize] as char).collect();
    state
        .db
        .lock()
        .unwrap()
        .execute(
            "INSERT INTO invitations(code_hash,expires) VALUES(?1,?2)",
            rusqlite::params![hash(&code), now() + 300],
        )
        .map_err(bad)?;
    Ok(Json(
        json!({"code":code.to_ascii_uppercase(),"expires_in":300,"public_url":state.config.read().await.public_url}),
    )
    .into_response())
}
async fn pair_request(S(state): S<State>, Json(body): Json<Value>) -> ApiResult {
    limited(&state, "pairing", 20, 60)?;
    let code = text(&body, "code", 30)?.replace(['-', ' '], "").to_ascii_lowercase();
    if code.len() == 16 {
        return Err(bad("This looks like a Sessions owner code. First use Server → Create pairing code on your computer."));
    }
    let name = text(&body, "name", 80)?;
    if name.is_empty() {
        return Err(bad("Give this device a name."));
    }
    let db = state.db.lock().unwrap();
    let n = db
        .execute(
            "DELETE FROM invitations WHERE code_hash=?1 AND expires>?2",
            rusqlite::params![hash(&code), now()],
        )
        .map_err(bad)?;
    if n != 1 {
        return Err(bad(
            "This pairing code is incorrect, used or expired. Create another on the computer.",
        ));
    }
    let id = secret();
    let poll = secret();
    db.execute(
        "INSERT INTO pending(id,name,poll_hash,expires) VALUES(?1,?2,?3,?4)",
        rusqlite::params![id, name, hash(&poll), now() + 300],
    )
    .map_err(bad)?;
    Ok(Json(json!({"id":id,"poll":poll,"verification":&id[..6]})).into_response())
}
async fn pair_claim(S(state): S<State>, Json(body): Json<Value>) -> ApiResult {
    let id = text(&body, "id", 64)?;
    let poll = text(&body, "poll", 64)?;
    limited(&state, &format!("claim:{id}"), 45, 60)?;
    if id.ends_with("-owner") {
        return claim_owner(&mut state.db.lock().unwrap(), id, poll);
    }
    let db = state.db.lock().unwrap();
    let record: Option<(String, String, String)> = db
        .query_row(
            "SELECT poll_hash,approved_token,device_id FROM pending WHERE id=?1 AND expires>?2",
            rusqlite::params![id, now()],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .ok();
    let Some((expected, token, device)) = record else {
        return Err(bad("Pairing expired or was declined."));
    };
    if !same(&hash(poll), &expected) {
        return Err(unauthorized());
    }
    if token.is_empty() {
        return Ok(Json(json!({"pending":true})).into_response());
    }
    db.execute("DELETE FROM pending WHERE id=?1", [id])
        .map_err(bad)?;
    Ok((
        [(
            header::SET_COOKIE,
            format!(
                "crate_device={token}; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=31536000"
            ),
        )],
        Json(json!({"token":token,"device_id":device})),
    )
        .into_response())
}
async fn pending(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    owner(&state, &headers)?;
    let db = state.db.lock().unwrap();
    let mut q = db
        .prepare(
            "SELECT id,name,0 FROM pending WHERE expires>?1 AND approved_token=''
             UNION ALL SELECT request_id,name,1 FROM owner_qr
             WHERE request_id IS NOT NULL AND expires>?1 AND approved=0",
        )
        .map_err(bad)?;
    let rows: Vec<Value> = q
        .query_map([now()], |r| {
            let id: String = r.get(0)?;
            Ok(json!({"verification":&id[..6],"id":id,"name":r.get::<_,String>(1)?,"owner":r.get::<_,bool>(2)?}))
        })
        .map_err(bad)?
        .filter_map(Result::ok)
        .collect();
    Ok(Json(rows).into_response())
}
async fn approve(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    write_owner(&state, &headers)?;
    let db = state.db.lock().unwrap();
    let name: String = db
        .query_row(
            "SELECT name FROM pending WHERE id=?1 AND expires>?2 AND approved_token=''",
            rusqlite::params![id, now()],
            |r| r.get(0),
        )
        .map_err(|_| bad("This request has expired."))?;
    let token = secret();
    let device = secret();
    db.execute(
        "INSERT INTO devices(id,name,token_hash,created) VALUES(?1,?2,?3,?4)",
        rusqlite::params![device, name, hash(&token), now()],
    )
    .map_err(bad)?;
    db.execute(
        "UPDATE pending SET approved_token=?1,device_id=?2 WHERE id=?3",
        rusqlite::params![token, device, id],
    )
    .map_err(bad)?;
    Ok(Json(json!({"ok":true})).into_response())
}
async fn reject(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    write_owner(&state, &headers)?;
    state
        .db
        .lock()
        .unwrap()
        .execute(if id.ends_with("-owner") { "DELETE FROM owner_qr WHERE request_id=?1" } else { "DELETE FROM pending WHERE id=?1" }, [id])
        .map_err(bad)?;
    Ok(Json(json!({"ok":true})).into_response())
}
async fn devices(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    owner(&state, &headers)?;
    let db = state.db.lock().unwrap();
    let mut q = db
        .prepare("SELECT id,name,created FROM devices WHERE revoked=0")
        .map_err(bad)?;
    let rows:Vec<Value>=q.query_map([],|r|Ok(json!({"id":r.get::<_,String>(0)?,"name":r.get::<_,String>(1)?,"created":r.get::<_,i64>(2)?}))).map_err(bad)?.filter_map(Result::ok).collect();
    Ok(Json(rows).into_response())
}
async fn revoke(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    write_owner(&state, &headers)?;
    state
        .db
        .lock()
        .unwrap()
        .execute("UPDATE devices SET revoked=1 WHERE id=?1", [&id])
        .map_err(bad)?;
    let ids: Vec<String> = state
        .sessions
        .lock()
        .await
        .iter()
        .filter(|(_, s)| s.device == id)
        .map(|(k, _)| k.clone())
        .collect();
    for key in ids {
        let _ = playback::stop(&state, &key, &id).await;
    }
    Ok(Json(json!({"ok":true})).into_response())
}
async fn list(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    auth(&state, &headers)?;
    Ok(Json(json!({"items":db::list(&state.db.lock().unwrap()).map_err(bad)?,"scanning":state.scanning.load(std::sync::atomic::Ordering::SeqCst)})).into_response())
}
async fn item(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    auth(&state, &headers)?;
    Ok(
        Json(db::item(&state.db.lock().unwrap(), &id).map_err(|_| bad("Item not found."))?)
            .into_response(),
    )
}
async fn edit(
    S(state): S<State>,
    headers: HeaderMap,
    Path(id): Path<String>,
    Json(body): Json<Value>,
) -> ApiResult {
    auth(&state, &headers)?;
    let db = state.db.lock().unwrap();
    let item = db::item(&db, &id).map_err(bad)?;
    let field = |key: &str, old: String| {
        max_text(
            &body,
            key,
            old,
            if key == "description" { 4000 } else { 300 },
        )
    };
    db.execute("UPDATE items SET title=?1,series=?2,season=?3,episode=?4,artist=?5,album=?6,track=?7,description=?8,edited=1 WHERE id=?9",rusqlite::params![field("title",item.title)?,field("series",item.series)?,body["season"].as_i64().unwrap_or(item.season).clamp(0,999),body["episode"].as_i64().unwrap_or(item.episode).clamp(0,9999),field("artist",item.artist)?,field("album",item.album)?,body["track"].as_i64().unwrap_or(item.track).clamp(0,9999),field("description",item.description)?,id]).map_err(bad)?;
    Ok(Json(json!({"ok":true})).into_response())
}
fn max_text(body: &Value, key: &str, old: String, max: usize) -> Result<String, ApiError> {
    if body[key].is_string() {
        Ok(text(body, key, max)?.to_owned())
    } else {
        Ok(old)
    }
}
async fn remove_item(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    auth(&state, &headers)?;
    state
        .db
        .lock()
        .unwrap()
        .execute("DELETE FROM items WHERE id=?1", [&id])
        .map_err(bad)?;
    Ok(Json(json!({"ok":true,"message":"Removed from this library. The original file remains on disk; rescanning can add it again."})).into_response())
}
async fn artwork(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    auth(&state, &headers)?;
    let name: String = state
        .db
        .lock()
        .unwrap()
        .query_row("SELECT artwork FROM items WHERE id=?1", [id], |r| r.get(0))
        .map_err(bad)?;
    if name.is_empty() || name.contains(['\\', '/']) {
        return Err(ApiError(StatusCode::NOT_FOUND, "No artwork.".into()));
    }
    let path = state.dir.join("artwork").join(name);
    let data = tokio::fs::read(&path)
        .await
        .map_err(|_| bad("Artwork is unavailable."))?;
    Ok((
        [
            (
                header::CONTENT_TYPE,
                mime_guess::from_path(path)
                    .first_or_octet_stream()
                    .to_string(),
            ),
            (header::CACHE_CONTROL, "private, max-age=300".into()),
        ],
        data,
    )
        .into_response())
}
async fn save_artwork(
    S(state): S<State>,
    headers: HeaderMap,
    Path(id): Path<String>,
    body: Bytes,
) -> ApiResult {
    auth(&state, &headers)?;
    db::item(&state.db.lock().unwrap(), &id).map_err(bad)?;
    let ext = library::image_type(&body).map_err(bad)?;
    let name = format!("{}-{}.{}", hash(&id), secret(), ext);
    tokio::fs::write(state.dir.join("artwork").join(&name), body)
        .await
        .map_err(bad)?;
    state
        .db
        .lock()
        .unwrap()
        .execute(
            "UPDATE items SET artwork=?1 WHERE id=?2",
            rusqlite::params![name, id],
        )
        .map_err(bad)?;
    Ok(Json(json!({"ok":true})).into_response())
}
async fn playlists(S(state): S<State>, headers: HeaderMap) -> ApiResult {
    auth(&state, &headers)?;
    let db = state.db.lock().unwrap();
    let mut q = db
        .prepare("SELECT id,name,items FROM playlists ORDER BY name COLLATE NOCASE")
        .map_err(bad)?;
    let rows:Vec<Value>=q.query_map([],|r|{let ids:String=r.get(2)?;Ok(json!({"id":r.get::<_,String>(0)?,"name":r.get::<_,String>(1)?,"items":serde_json::from_str::<Value>(&ids).unwrap_or(json!([]))}))}).map_err(bad)?.filter_map(Result::ok).collect();
    Ok(Json(rows).into_response())
}
async fn save_playlist(
    S(state): S<State>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> ApiResult {
    auth(&state, &headers)?;
    let name = text(&body, "name", 120)?;
    if name.is_empty() {
        return Err(bad("Name the playlist."));
    }
    let id = body["id"]
        .as_str()
        .filter(|s| s.len() == 64 && s.chars().all(|c| c.is_ascii_hexdigit()))
        .map(str::to_owned)
        .unwrap_or_else(secret);
    let ids: Vec<String> = body["items"]
        .as_array()
        .unwrap_or(&vec![])
        .iter()
        .filter_map(|i| i.as_str())
        .take(5000)
        .map(str::to_owned)
        .collect();
    let db = state.db.lock().unwrap();
    for item in &ids {
        if !db::item(&db, item).is_ok_and(|i| i.kind == "music") {
            return Err(bad("Choose songs from your library."));
        }
    }
    db.execute("INSERT INTO playlists(id,name,items) VALUES(?1,?2,?3) ON CONFLICT(id) DO UPDATE SET name=excluded.name,items=excluded.items",rusqlite::params![id,name,serde_json::to_string(&ids).unwrap()]).map_err(bad)?;
    Ok(Json(json!({"id":id})).into_response())
}
async fn remove_playlist(
    S(state): S<State>,
    headers: HeaderMap,
    Path(id): Path<String>,
) -> ApiResult {
    auth(&state, &headers)?;
    state
        .db
        .lock()
        .unwrap()
        .execute("DELETE FROM playlists WHERE id=?1", [id])
        .map_err(bad)?;
    Ok(Json(json!({"ok":true})).into_response())
}
async fn start(
    S(state): S<State>,
    headers: HeaderMap,
    Json(body): Json<playback::Start>,
) -> ApiResult {
    let device = auth(&state, &headers)?;
    let value = playback::start(&state, &device, body).await.map_err(bad)?;
    Ok(Json(value).into_response())
}
async fn stop(S(state): S<State>, headers: HeaderMap, Path(id): Path<String>) -> ApiResult {
    let device = auth(&state, &headers)?;
    playback::stop(&state, &id, &device).await.map_err(bad)?;
    Ok(Json(json!({"ok":true})).into_response())
}
async fn stream(
    S(state): S<State>,
    headers: HeaderMap,
    Path((id, name)): Path<(String, String)>,
) -> ApiResult {
    let device = auth(&state, &headers)?;
    playback::serve(&state, &id, &name, &device, &headers)
        .await
        .map_err(bad)
}
#[derive(Deserialize)]
struct Progress {
    item_id: String,
    position: f64,
    session_id: Option<String>,
}
async fn progress(S(state): S<State>, headers: HeaderMap, Json(p): Json<Progress>) -> ApiResult {
    let device = auth(&state, &headers)?;
    if !p.position.is_finite() {
        return Err(bad("Invalid playback position."));
    }
    let item = db::item(&state.db.lock().unwrap(), &p.item_id).map_err(bad)?;
    let position = p.position.clamp(0.0, item.duration.max(0.0));
    state.db.lock().unwrap().execute("INSERT INTO progress(item_id,position,duration,updated) VALUES(?1,?2,?3,?4) ON CONFLICT(item_id) DO UPDATE SET position=excluded.position,duration=excluded.duration,updated=excluded.updated",rusqlite::params![item.id,position,item.duration,now()]).map_err(bad)?;
    if let Some(id) = p.session_id {
        if let Some(s) = state.sessions.lock().await.get_mut(&id) {
            if s.device == device {
                s.last = now();
            }
        }
    }
    Ok(Json(json!({"ok":true})).into_response())
}

fn web_dir() -> PathBuf {
    std::env::var_os("CRATE_MEDIA_WEB")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            let beside = std::env::current_exe()
                .unwrap_or_default()
                .parent()
                .unwrap_or(std::path::Path::new("."))
                .join("web");
            if beside.is_dir() {
                beside
            } else {
                PathBuf::from("web/dist")
            }
        })
}
async fn index() -> Response {
    web_asset("index.html").await
}
async fn asset(Path(path): Path<String>) -> Response {
    web_asset(&path).await
}
async fn web_asset(path: &str) -> Response {
    if path.contains("..")
        || path.contains('\\')
        || path.starts_with('/')
        || !path
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || "/-_.".contains(c))
    {
        return StatusCode::NOT_FOUND.into_response();
    }
    let root = web_dir();
    let path = root.join(path);
    let Ok(real) = std::fs::canonicalize(&path) else {
        return (
            StatusCode::NOT_FOUND,
            "Crate media's browser files are missing. Reinstall the release package.",
        )
            .into_response();
    };
    let Ok(root) = std::fs::canonicalize(root) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    if !real.starts_with(root) || !real.is_file() {
        return StatusCode::NOT_FOUND.into_response();
    }
    match tokio::fs::read(&real).await {
        Ok(bytes) => (
            [
                (
                    header::CONTENT_TYPE,
                    mime_guess::from_path(&real)
                        .first_or_octet_stream()
                        .to_string(),
                ),
                (header::CACHE_CONTROL, "no-cache".into()),
            ],
            bytes,
        )
            .into_response(),
        Err(_) => StatusCode::NOT_FOUND.into_response(),
    }
}
