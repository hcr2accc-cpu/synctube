//! Downloading songs and playlists as MP3 files (with no ads or third-party
//! websites). Reuses the player's stream resolver (including any YouTube login
//! / Premium 256 kbps audio) and cached audio when available, then converts to
//! high-quality MP3 with ffmpeg (auto-downloaded once on first use if missing).

use std::collections::HashSet;
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;

use crate::cache::AudioCache;
use crate::paths;
use crate::ytdlp::{AudioQuality, Resolver};

#[cfg(windows)]
const FFMPEG_EXE: &str = "ffmpeg.exe";
#[cfg(not(windows))]
const FFMPEG_EXE: &str = "ffmpeg";

#[cfg(windows)]
const FFMPEG_URL: &str =
    "https://github.com/yt-dlp/FFmpeg-Builds/releases/latest/download/ffmpeg-master-latest-win64-gpl.zip";
#[cfg(all(not(windows), target_arch = "aarch64"))]
const FFMPEG_URL: &str =
    "https://github.com/yt-dlp/FFmpeg-Builds/releases/latest/download/ffmpeg-master-latest-linuxarm64-gpl.tar.xz";
#[cfg(all(not(windows), not(target_arch = "aarch64")))]
const FFMPEG_URL: &str =
    "https://github.com/yt-dlp/FFmpeg-Builds/releases/latest/download/ffmpeg-master-latest-linux64-gpl.tar.xz";

/// Bytes per HTTP Range chunk (fast without triggering YouTube's single-stream throttle).
const CHUNK: u64 = 2 * 1024 * 1024;
/// Upper safety cap per track (500 MB).
const MAX_FILE: u64 = 500 * 1024 * 1024;
const STREAM_TIMEOUT: Duration = Duration::from_secs(45);
const FFMPEG_TIMEOUT: Duration = Duration::from_secs(300);

/// One song to download.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DownloadItem {
    pub youtube_id: String,
    pub title: String,
    pub channel: Option<String>,
}

/// What step the downloader is currently on.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum DownloadStage {
    #[default]
    Resolving,
    PreparingFfmpeg,
    Downloading,
    Converting,
    Done,
}

/// Snapshot of the active (or most recently finished) download for the UI.
#[derive(Debug, Clone, PartialEq)]
pub struct DownloadView {
    pub active: bool,
    /// Playlist name or song title.
    pub label: String,
    pub current_song: Option<String>,
    pub stage: DownloadStage,
    /// Songs finished (downloaded + skipped).
    pub done: usize,
    pub total: usize,
    pub failed: usize,
    pub skipped: usize,
    /// Progress of the current file or ffmpeg download (0.0..=1.0).
    pub file_progress: Option<f32>,
    /// Folder where files are saved.
    pub dest_dir: PathBuf,
    /// YouTube ids currently queued/downloading in this batch.
    pub active_ids: HashSet<String>,
    /// Final human-readable summary once finished (kept until dismissed).
    pub summary: Option<String>,
    pub had_error: bool,
}

#[derive(Debug)]
pub enum DownloadError {
    Cancelled,
    HttpStatus(u16),
    Other(String),
}

impl std::fmt::Display for DownloadError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Cancelled => f.write_str("otkazano"),
            Self::HttpStatus(c) => write!(f, "HTTP {c}"),
            Self::Other(s) => f.write_str(s),
        }
    }
}

/// Default folder where SyncTube saves downloaded music: `Downloads/SyncTube`.
pub fn downloads_root() -> PathBuf {
    let base =
        crate::cookies::downloads_dir().unwrap_or_else(|| paths::app_dir().join("downloads"));
    base.join("SyncTube")
}

/// Destination folder for a single song (`Downloads/SyncTube`) or a named
/// playlist (`Downloads/SyncTube/<Playlist>`).
pub fn dest_dir(playlist_name: Option<&str>) -> PathBuf {
    let root = downloads_root();
    match playlist_name {
        Some(name) if !name.trim().is_empty() => root.join(sanitize_filename(name)),
        _ => root,
    }
}

/// Turns an arbitrary YouTube title or playlist name into a safe cross-platform
/// file or folder name (preserving Serbian/Unicode letters).
pub fn sanitize_filename(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut last_space = true;
    for ch in raw.chars() {
        let bad =
            ch.is_control() || matches!(ch, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*');
        if bad || ch.is_whitespace() {
            if !last_space {
                out.push(' ');
                last_space = true;
            }
        } else {
            out.push(ch);
            last_space = false;
        }
    }
    let trimmed = out.trim_matches(|c: char| c.is_whitespace() || c == '.');
    // Cap length at 120 Unicode scalar values so Windows MAX_PATH stays safe.
    let mut capped: String = trimmed.chars().take(120).collect();
    capped = capped
        .trim_end_matches(|c: char| c.is_whitespace() || c == '.')
        .to_string();
    if capped.is_empty() {
        return "pesma".to_string();
    }
    if is_windows_reserved(&capped) {
        capped.insert(0, '_');
    }
    capped
}

fn is_windows_reserved(name: &str) -> bool {
    let stem = name.split('.').next().unwrap_or(name).to_ascii_uppercase();
    matches!(
        stem.as_str(),
        "CON"
            | "PRN"
            | "AUX"
            | "NUL"
            | "COM1"
            | "COM2"
            | "COM3"
            | "COM4"
            | "COM5"
            | "COM6"
            | "COM7"
            | "COM8"
            | "COM9"
            | "LPT1"
            | "LPT2"
            | "LPT3"
            | "LPT4"
            | "LPT5"
            | "LPT6"
            | "LPT7"
            | "LPT8"
            | "LPT9"
    )
}

/// Builds the output filename (numbered for playlists, plain for single songs).
pub fn track_filename(playlist_pos: Option<(usize, usize)>, title: &str, ext: &str) -> String {
    let clean = sanitize_filename(title);
    match playlist_pos {
        Some((idx, total)) => {
            let width = if total >= 100 { 3 } else { 2 };
            format!("{:0width$} - {clean}.{ext}", idx + 1)
        }
        None => format!("{clean}.{ext}"),
    }
}

/// Native extension for fallback when ffmpeg is unavailable.
pub fn fallback_ext(quality: Option<&AudioQuality>) -> &'static str {
    match quality.map(|q| q.codec.as_str()) {
        Some(c) if c.starts_with("mp4a") || c.eq_ignore_ascii_case("aac") => "m4a",
        Some(c) if c.starts_with("opus") => "webm",
        _ => "m4a",
    }
}

/// Locates ffmpeg next to the exe, in `<app_dir>/bin/`, or on `PATH`.
pub fn find_ffmpeg() -> Option<PathBuf> {
    paths::find_tool(FFMPEG_EXE)
}

/// Downloads and extracts `ffmpeg` into `<app_dir>/bin/` (blocking).
pub fn install_ffmpeg(mut progress: impl FnMut(u64, Option<u64>)) -> Result<PathBuf, String> {
    if let Some(p) = find_ffmpeg() {
        return Ok(p);
    }
    let bin = paths::bin_dir();
    fs::create_dir_all(&bin).map_err(|e| format!("{}: {e}", bin.display()))?;
    let archive_name = if cfg!(windows) {
        "ffmpeg-download.zip"
    } else {
        "ffmpeg-download.tar.xz"
    };
    let archive = bin.join(archive_name);
    let dl = crate::deps::download(&crate::deps::agent(), FFMPEG_URL, &archive, |d, t| {
        progress(d, t)
    });
    let dest = bin.join(FFMPEG_EXE);
    let extracted = dl.and_then(|()| extract_ffmpeg(&archive, &dest));
    let _ = fs::remove_file(&archive);
    extracted?;
    make_executable(&dest)?;
    verify_ffmpeg(&dest)?;
    tracing::info!(path = %dest.display(), "ffmpeg installed");
    Ok(dest)
}

#[cfg(windows)]
fn extract_ffmpeg(archive: &Path, dest: &Path) -> Result<(), String> {
    let file = fs::File::open(archive).map_err(|e| format!("{}: {e}", archive.display()))?;
    let mut zip = zip::ZipArchive::new(file).map_err(|e| format!("zip: {e}"))?;
    for i in 0..zip.len() {
        let mut entry = zip.by_index(i).map_err(|e| format!("zip: {e}"))?;
        let full = entry.name().map(|n| n.into_owned()).unwrap_or_default();
        let base = full.rsplit(['/', '\\']).next().unwrap_or("");
        if entry.is_dir() || !base.eq_ignore_ascii_case(FFMPEG_EXE) {
            continue;
        }
        let part = dest.with_extension("part");
        let mut out = fs::File::create(&part).map_err(|e| format!("{}: {e}", part.display()))?;
        std::io::copy(&mut entry, &mut out).map_err(|e| format!("zip: {e}"))?;
        out.flush().map_err(|e| e.to_string())?;
        drop(out);
        if fs::metadata(&part).map(|m| m.len()).unwrap_or(0) == 0 {
            let _ = fs::remove_file(&part);
            return Err("zip: ffmpeg.exe is empty".into());
        }
        let _ = fs::remove_file(dest);
        return fs::rename(&part, dest).map_err(|e| format!("{}: {e}", dest.display()));
    }
    Err("zip: ffmpeg.exe not found in archive".into())
}

#[cfg(not(windows))]
fn extract_ffmpeg(archive: &Path, dest: &Path) -> Result<(), String> {
    let dir = dest.with_extension("extract.d");
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let out = crate::proc::std_command("tar")
        .arg("-xJf")
        .arg(archive)
        .arg("-C")
        .arg(&dir)
        .output()
        .map_err(|e| format!("tar: {e}"))?;
    let result = if !out.status.success() {
        Err("tar: failed to extract ffmpeg archive".into())
    } else if let Some(found) = find_file_recursive(&dir, FFMPEG_EXE) {
        let _ = fs::remove_file(dest);
        fs::rename(&found, dest).map_err(|e| format!("{}: {e}", dest.display()))
    } else {
        Err("tar: ffmpeg not found in archive".into())
    };
    let _ = fs::remove_dir_all(&dir);
    result
}

#[cfg(not(windows))]
fn find_file_recursive(dir: &Path, target: &str) -> Option<PathBuf> {
    let rd = fs::read_dir(dir).ok()?;
    for entry in rd.flatten() {
        let p = entry.path();
        if p.is_dir() {
            if let Some(found) = find_file_recursive(&p, target) {
                return Some(found);
            }
        } else if p
            .file_name()
            .and_then(|n| n.to_str())
            .is_some_and(|n| n == target)
        {
            return Some(p);
        }
    }
    None
}

#[cfg(unix)]
fn make_executable(path: &Path) -> Result<(), String> {
    use std::os::unix::fs::PermissionsExt;
    fs::set_permissions(path, fs::Permissions::from_mode(0o755))
        .map_err(|e| format!("{}: {e}", path.display()))
}

#[cfg(not(unix))]
fn make_executable(_path: &Path) -> Result<(), String> {
    Ok(())
}

fn verify_ffmpeg(exe: &Path) -> Result<(), String> {
    let out = crate::proc::std_command(exe)
        .arg("-version")
        .output()
        .map_err(|e| format!("{}: {e}", exe.display()))?;
    if !out.status.success() {
        return Err(format!("{} -version failed", exe.display()));
    }
    Ok(())
}

/// Opens `dir` in the system file manager (Explorer / Finder / xdg-open).
pub fn open_folder(dir: &Path) {
    let _ = fs::create_dir_all(dir);
    #[cfg(windows)]
    {
        let _ = std::process::Command::new("explorer").arg(dir).spawn();
    }
    #[cfg(target_os = "macos")]
    {
        let _ = std::process::Command::new("open").arg(dir).spawn();
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let _ = std::process::Command::new("xdg-open").arg(dir).spawn();
    }
}

/// Downloads one song to `dest_dir`. Returns `Ok(true)` if newly downloaded,
/// `Ok(false)` if skipped because it already existed (for playlists).
#[allow(clippy::too_many_arguments)]
pub async fn download_one(
    resolver: &Resolver,
    cache: Option<&AudioCache>,
    ffmpeg: Option<&Path>,
    item: &DownloadItem,
    dest_dir: &Path,
    playlist_pos: Option<(usize, usize)>,
    cancel: &Arc<AtomicBool>,
    mut on_stage: impl FnMut(DownloadStage, Option<f32>) + Send + 'static,
) -> Result<bool, DownloadError> {
    if cancel.load(Ordering::Relaxed) {
        return Err(DownloadError::Cancelled);
    }
    fs::create_dir_all(dest_dir).map_err(|e| DownloadError::Other(e.to_string()))?;

    let target_mp3 = dest_dir.join(track_filename(playlist_pos, &item.title, "mp3"));
    if playlist_pos.is_some()
        && ffmpeg.is_some()
        && fs::metadata(&target_mp3).is_ok_and(|m| m.len() > 0)
    {
        return Ok(false);
    }

    if resolver.is_fake() {
        on_stage(DownloadStage::Downloading, Some(0.5));
        tokio::time::sleep(Duration::from_millis(60)).await;
        if cancel.load(Ordering::Relaxed) {
            return Err(DownloadError::Cancelled);
        }
        let dest = if ffmpeg.is_some() {
            target_mp3
        } else {
            dest_dir.join(track_filename(playlist_pos, &item.title, "mp3"))
        };
        fs::write(&dest, format!("fake-mp3:{}", item.youtube_id))
            .map_err(|e| DownloadError::Other(e.to_string()))?;
        on_stage(DownloadStage::Done, Some(1.0));
        return Ok(true);
    }

    // Reuse cached audio if the player already downloaded it.
    let cached_path = cache.and_then(|c| c.path(&item.youtube_id));
    let mut temp_raw: Option<PathBuf> = None;
    let mut quality: Option<AudioQuality> = None;

    let raw_input = if let Some(p) = cached_path {
        p
    } else {
        on_stage(DownloadStage::Resolving, None);
        let mut info = resolver
            .stream_info(&item.youtube_id)
            .await
            .map_err(DownloadError::Other)?;
        quality = info.audio_quality.clone();

        let part = dest_dir.join(format!(".synctube-dl-{}.part", item.youtube_id));
        temp_raw = Some(part.clone());
        let progress_cb = Arc::new(std::sync::Mutex::new(on_stage));

        let attempt = download_with_progress(&info.url, &part, cancel, &progress_cb).await;
        let final_res = match attempt {
            Err(DownloadError::HttpStatus(403 | 410)) => {
                // Stream URL expired or refused: invalidate and resolve once more.
                resolver.invalidate(&item.youtube_id);
                info = resolver
                    .stream_info(&item.youtube_id)
                    .await
                    .map_err(DownloadError::Other)?;
                quality = info.audio_quality.clone();
                download_with_progress(&info.url, &part, cancel, &progress_cb).await
            }
            other => other,
        };
        if let Err(e) = final_res {
            let _ = fs::remove_file(&part);
            return Err(e);
        }
        on_stage = Arc::try_unwrap(progress_cb)
            .ok()
            .and_then(|m| m.into_inner().ok())
            .expect("progress callback released");
        part
    };

    if cancel.load(Ordering::Relaxed) {
        if let Some(t) = temp_raw {
            let _ = fs::remove_file(t);
        }
        return Err(DownloadError::Cancelled);
    }

    let result = if let Some(ff) = ffmpeg {
        on_stage(DownloadStage::Converting, None);
        convert_to_mp3(
            ff,
            &raw_input,
            &target_mp3,
            &item.title,
            item.channel.as_deref(),
        )
        .await
        .map_err(DownloadError::Other)
    } else {
        // Fallback if ffmpeg could not be obtained: save raw audio stream.
        let ext = fallback_ext(quality.as_ref());
        let dest = dest_dir.join(track_filename(playlist_pos, &item.title, ext));
        if playlist_pos.is_some() && fs::metadata(&dest).is_ok_and(|m| m.len() > 0) {
            if let Some(t) = temp_raw {
                let _ = fs::remove_file(t);
            }
            return Ok(false);
        }
        if temp_raw.is_some() {
            let _ = fs::remove_file(&dest);
            fs::rename(&raw_input, &dest)
                .map_err(|e| DownloadError::Other(e.to_string()))
                .inspect(|_| {
                    temp_raw = None;
                })
        } else {
            fs::copy(&raw_input, &dest)
                .map(|_| ())
                .map_err(|e| DownloadError::Other(e.to_string()))
        }
    };

    if let Some(t) = temp_raw {
        let _ = fs::remove_file(t);
    }
    result?;
    on_stage(DownloadStage::Done, Some(1.0));
    Ok(true)
}

async fn download_with_progress<F>(
    url: &str,
    part: &Path,
    cancel: &Arc<AtomicBool>,
    cb: &Arc<std::sync::Mutex<F>>,
) -> Result<(), DownloadError>
where
    F: FnMut(DownloadStage, Option<f32>) + Send + 'static,
{
    let url = url.to_string();
    let part = part.to_path_buf();
    let cancel = cancel.clone();
    let cb = cb.clone();
    tokio::task::spawn_blocking(move || {
        fetch_stream(&url, &part, &cancel, |done, total| {
            let frac = total
                .filter(|t| *t > 0)
                .map(|t| (done as f32 / t as f32).clamp(0.0, 1.0));
            if let Ok(mut f) = cb.lock() {
                f(DownloadStage::Downloading, frac);
            }
        })
    })
    .await
    .map_err(|e| DownloadError::Other(e.to_string()))?
}

fn total_from_content_range(v: &str) -> Option<u64> {
    v.rsplit('/').next()?.trim().parse().ok()
}

fn fetch_stream(
    url: &str,
    part: &Path,
    cancel: &AtomicBool,
    mut progress: impl FnMut(u64, Option<u64>),
) -> Result<(), DownloadError> {
    if !url.starts_with("https://") && !url.starts_with("http://") {
        return Err(DownloadError::Other("neispravan stream URL".into()));
    }
    let agent = ureq::Agent::config_builder()
        .timeout_global(Some(STREAM_TIMEOUT))
        .http_status_as_error(true)
        .build()
        .new_agent();
    let mut out = fs::File::create(part).map_err(|e| DownloadError::Other(e.to_string()))?;
    let mut done: u64 = 0;
    let mut total: Option<u64>;
    let mut last_report: u64 = 0;
    let mut buf = vec![0u8; 64 * 1024];
    progress(0, None);

    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err(DownloadError::Cancelled);
        }
        let end = done + CHUNK - 1;
        let mut resp = agent
            .get(url)
            .header("Range", &format!("bytes={done}-{end}"))
            .call()
            .map_err(|e| match e {
                ureq::Error::StatusCode(code) => DownloadError::HttpStatus(code),
                other => DownloadError::Other(other.to_string()),
            })?;
        let partial = resp.status().as_u16() == 206;
        if partial {
            total = resp
                .headers()
                .get("content-range")
                .and_then(|v| v.to_str().ok())
                .and_then(total_from_content_range);
        } else {
            total = resp.body().content_length();
        }
        if total.is_some_and(|t| t > MAX_FILE) {
            return Err(DownloadError::Other("fajl je prevelik".into()));
        }
        let mut reader = resp.body_mut().with_config().limit(MAX_FILE).reader();
        let mut got: u64 = 0;
        loop {
            if cancel.load(Ordering::Relaxed) {
                return Err(DownloadError::Cancelled);
            }
            let n = reader
                .read(&mut buf)
                .map_err(|e| DownloadError::Other(e.to_string()))?;
            if n == 0 {
                break;
            }
            out.write_all(&buf[..n])
                .map_err(|e| DownloadError::Other(e.to_string()))?;
            got += n as u64;
            done += n as u64;
            if done > MAX_FILE {
                return Err(DownloadError::Other("fajl je prevelik".into()));
            }
            if done - last_report >= 128 * 1024 {
                last_report = done;
                progress(done, total);
            }
        }
        progress(done, total);
        let finished = match total {
            Some(t) => done >= t,
            None => !partial || got < CHUNK,
        };
        if !partial || finished {
            break;
        }
        if got == 0 {
            return Err(DownloadError::Other("prazan odgovor".into()));
        }
    }
    if total.is_some_and(|t| done < t) || done == 0 {
        return Err(DownloadError::Other("nepotpuno preuzimanje".into()));
    }
    out.flush()
        .map_err(|e| DownloadError::Other(e.to_string()))?;
    Ok(())
}

async fn convert_to_mp3(
    ffmpeg: &Path,
    input: &Path,
    dest: &Path,
    title: &str,
    artist: Option<&str>,
) -> Result<(), String> {
    let tmp = dest.with_extension("mp3.tmp");
    let _ = fs::remove_file(&tmp);

    let mut cmd = crate::proc::command(ffmpeg);
    cmd.args(["-y", "-v", "error", "-i"]).arg(input).args([
        "-vn",
        "-c:a",
        "libmp3lame",
        "-q:a",
        "0",
        "-id3v2_version",
        "3",
        "-metadata",
        &format!("title={title}"),
    ]);
    if let Some(a) = artist.filter(|a| !a.trim().is_empty()) {
        cmd.args(["-metadata", &format!("artist={a}")]);
    }
    cmd.args(["-f", "mp3"]).arg(&tmp);

    let child = cmd.spawn().map_err(|e| format!("ffmpeg: {e}"))?;
    crate::proc::bind_to_job(&child);
    let out = tokio::time::timeout(FFMPEG_TIMEOUT, child.wait_with_output())
        .await
        .map_err(|_| {
            let _ = fs::remove_file(&tmp);
            "ffmpeg: isteklo vreme konverzije".to_string()
        })?
        .map_err(|e| {
            let _ = fs::remove_file(&tmp);
            format!("ffmpeg: {e}")
        })?;
    if !out.status.success() {
        let _ = fs::remove_file(&tmp);
        let stderr = String::from_utf8_lossy(&out.stderr);
        let msg = stderr.lines().last().unwrap_or("konverzija nije uspela");
        return Err(format!("ffmpeg: {}", msg.trim()));
    }
    let _ = fs::remove_file(dest);
    fs::rename(&tmp, dest).map_err(|e| {
        let _ = fs::remove_file(&tmp);
        e.to_string()
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitizes_filenames_and_preserves_serbian() {
        assert_eq!(
            sanitize_filename("Đorđe Balašević — Priča o Vasi Ladačkom (Official)"),
            "Đorđe Balašević — Priča o Vasi Ladačkom (Official)"
        );
        assert_eq!(
            sanitize_filename("Artist: Song / Remix? *Live* <2026>"),
            "Artist Song Remix Live 2026"
        );
        assert_eq!(sanitize_filename("...  ..."), "pesma");
        assert_eq!(sanitize_filename("CON"), "_CON");
        assert_eq!(sanitize_filename("nul.txt"), "_nul.txt");
        let long = "a".repeat(200);
        assert_eq!(sanitize_filename(&long).chars().count(), 120);
    }

    #[test]
    fn formats_single_and_playlist_filenames() {
        assert_eq!(track_filename(None, "Pesma: 1", "mp3"), "Pesma 1.mp3");
        assert_eq!(
            track_filename(Some((0, 12)), "Prva pesma", "mp3"),
            "01 - Prva pesma.mp3"
        );
        assert_eq!(
            track_filename(Some((9, 120)), "Deseta", "mp3"),
            "010 - Deseta.mp3"
        );
    }

    #[tokio::test]
    async fn fake_download_writes_file_and_skips_existing_in_playlist() {
        let dir = std::env::temp_dir().join(format!("synctube-dl-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let resolver = Resolver::new(None, true);
        let cancel = Arc::new(AtomicBool::new(false));
        let item = DownloadItem {
            youtube_id: "dQw4w9WgXcQ".into(),
            title: "Test Pesma / Uživo".into(),
            channel: Some("Kanal".into()),
        };
        let wrote = download_one(
            &resolver,
            None,
            Some(Path::new("ffmpeg")),
            &item,
            &dir,
            Some((0, 5)),
            &cancel,
            |_, _| {},
        )
        .await
        .unwrap();
        assert!(wrote);
        let expected = dir.join("01 - Test Pesma Uživo.mp3");
        assert!(expected.is_file());

        // Second run in playlist mode skips already-downloaded file.
        let wrote_again = download_one(
            &resolver,
            None,
            Some(Path::new("ffmpeg")),
            &item,
            &dir,
            Some((0, 5)),
            &cancel,
            |_, _| {},
        )
        .await
        .unwrap();
        assert!(!wrote_again);

        let _ = fs::remove_dir_all(&dir);
    }
}
