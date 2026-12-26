//! yt-dlp wrapper: stream URL resolution (cached, deduplicated, prefetchable)
//! and metadata resolution for `Add`. Everything runs as async child processes.

use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde_json::Value;
use shared::youtube::{parse_youtube_url, watch_url, YoutubeRef};
use shared::TrackInfo;
use tokio::sync::oneshot;

use crate::strings;

/// Resolved stream URLs are reused for this long (they expire after ~6 h).
const CACHE_TTL: Duration = Duration::from_secs(60 * 60);
const STREAM_TIMEOUT: Duration = Duration::from_secs(45);
const META_TIMEOUT: Duration = Duration::from_secs(120);
const OEMBED_TIMEOUT: Duration = Duration::from_secs(5);
const SEARCH_TIMEOUT: Duration = Duration::from_secs(40);
const COUNTS_TIMEOUT: Duration = Duration::from_secs(8);
const BROWSER_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";
/// How many results a YouTube search returns.
pub const SEARCH_RESULTS: usize = 20;
/// How many songs of a YouTube mix are looked at.
const MIX_SONGS: usize = 25;
/// Duration used for synthetic tracks in fake mode without yt-dlp.
pub const FAKE_DURATION_MS: u64 = 30_000;

/// yt-dlp format selection: the audio stream, plus a separate video stream
/// (up to 1080p, H.264 preferred for hardware decoding) for video mode.
/// One run yields both, so video mode costs no extra resolve time; nothing
/// is merged (mpv plays the two streams together).
///
/// Audio: YouTube Premium's 256 kbps AAC (format 141) when the login has
/// Premium and the song offers it, otherwise Opus (webm).
const FORMAT: &str = concat!(
    "bv*[height<=1080][vcodec^=avc1]+141/",
    "bv*[height<=1080][vcodec^=avc1]+ba[ext=webm]/",
    "bv*[height<=1080]+141/",
    "bv*[height<=1080]+ba[ext=webm]/",
    "bv*[height<=1080]+ba/",
    "141/ba[ext=webm]/ba"
);

/// Details about the selected audio stream (for display in the player).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AudioQuality {
    pub format_id: String,
    pub codec: String,
    pub abr_kbps: Option<u32>,
    /// True when YouTube served a Premium high-bitrate stream (256 kbps AAC/Opus).
    pub premium: bool,
}

impl AudioQuality {
    pub fn label(&self) -> String {
        if self.premium {
            match self.abr_kbps {
                Some(k) => format!("Premium · {k} kbps"),
                None => "Premium · 256 kbps".into(),
            }
        } else {
            let codec = match self.codec.as_str() {
                c if c.starts_with("opus") => "Opus",
                c if c.starts_with("mp4a") => "AAC",
                "" => "Audio",
                c => c,
            };
            match self.abr_kbps {
                Some(k) => format!("{codec} · {k} kbps"),
                None => codec.into(),
            }
        }
    }
}

/// Result of checking the YouTube login.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LoginStatus {
    /// `Some(true)` = Premium 256 kbps audio detected; `Some(false)` = standard account;
    /// `None` = login works, Premium could not be probed.
    pub premium: Option<bool>,
}

/// A resolved audio stream.
#[derive(Debug, Clone, PartialEq)]
pub struct StreamInfo {
    pub url: String,
    /// Known when yt-dlp reports it (used to fill in quick-added tracks).
    pub duration_ms: Option<u64>,
    /// The matching video-only stream, for video mode.
    pub video_url: Option<String>,
    /// Audio quality metadata for display (e.g. Premium 256 kbps / Opus 130 kbps).
    pub audio_quality: Option<AudioQuality>,
}

/// One YouTube search result: a video, or a playlist.
#[derive(Debug, Clone, PartialEq)]
pub struct SearchHit {
    /// Video id, or playlist id when `playlist` is set.
    pub youtube_id: String,
    pub title: String,
    pub channel: Option<String>,
    pub duration_ms: Option<u64>,
    pub playlist: bool,
    /// Video whose thumbnail stands for the hit.
    pub thumb_id: Option<String>,
    /// Number of songs in a playlist, when YouTube tells.
    pub count: Option<usize>,
}

impl SearchHit {
    /// The link that adds this hit to the queue.
    pub fn url(&self) -> String {
        if self.playlist {
            shared::youtube::playlist_url(&self.youtube_id)
        } else {
            watch_url(&self.youtube_id)
        }
    }
}

type Waiters = Vec<oneshot::Sender<Result<StreamInfo, String>>>;

#[derive(Default)]
struct Inner {
    cache: HashMap<String, (StreamInfo, Instant)>,
    inflight: HashMap<String, Waiters>,
    /// Prefetches waiting for their turn.
    queued: HashSet<String>,
    /// Bumped when the login changes: results of runs started before that
    /// are not cached (they were fetched with the old login).
    login_gen: u64,
}

/// yt-dlp runs at once for background work (prefetch, durations). Several
/// parallel runs slow down the one a song is waiting for.
const BACKGROUND_RESOLVES: usize = 1;

/// Browsers yt-dlp can read the YouTube login from (`--cookies-from-browser`),
/// as (yt-dlp name, display name). On Windows only Firefox: Chromium
/// browsers lock and app-bound-encrypt their cookies there, so their users
/// import a cookies.txt export instead (see [`crate::cookies`]).
#[cfg(windows)]
pub const LOGIN_BROWSERS: &[(&str, &str)] = &[("firefox", "Firefox")];
#[cfg(not(windows))]
pub const LOGIN_BROWSERS: &[(&str, &str)] = &[
    ("firefox", "Firefox"),
    ("chrome", "Chrome"),
    ("chromium", "Chromium"),
    ("edge", "Edge"),
    ("brave", "Brave"),
    ("opera", "Opera"),
    ("vivaldi", "Vivaldi"),
];

/// A login source this build offers: a browser of [`LOGIN_BROWSERS`], or
/// the imported cookies file.
pub fn is_login_source(id: &str) -> bool {
    id == crate::cookies::FILE_LOGIN || LOGIN_BROWSERS.iter().any(|(b, _)| *b == id)
}

/// Whether a yt-dlp run uses the browser login.
#[derive(Debug, Clone, Copy, PartialEq)]
enum Login {
    /// Use it when set; if reading it fails, run again without it.
    Auto,
    /// Never (updates, version, search, and mixes so history/recommendations stay local).
    Off,
    /// Only with it, and no fallback (the login check).
    Required,
}

#[derive(Clone)]
pub struct Resolver {
    yt_dlp: Option<PathBuf>,
    fake: bool,
    inner: Arc<Mutex<Inner>>,
    background: Arc<tokio::sync::Semaphore>,
    /// Browser whose YouTube login yt-dlp uses (age-restricted songs,
    /// Premium audio). Shared by every clone.
    login: Arc<Mutex<Option<String>>>,
    /// JavaScript runtime for runs with a login (see [`crate::jsruntime`]).
    js: Arc<Mutex<Option<crate::jsruntime::JsRuntime>>>,
}

impl Resolver {
    pub fn new(yt_dlp: Option<PathBuf>, fake: bool) -> Self {
        Self {
            yt_dlp,
            fake,
            inner: Arc::default(),
            background: Arc::new(tokio::sync::Semaphore::new(BACKGROUND_RESOLVES)),
            login: Arc::default(),
            js: Arc::default(),
        }
    }

    pub fn is_fake(&self) -> bool {
        self.fake
    }

    pub fn set_path(&mut self, yt_dlp: Option<PathBuf>) {
        self.yt_dlp = yt_dlp;
    }

    /// Sets where the YouTube login comes from (`None`: no login). Cached
    /// stream URLs are dropped every time, even for the same source (a newly
    /// imported cookies file), since the login changes what YouTube hands
    /// out (Premium formats, age-restricted songs).
    pub fn set_login_browser(&self, browser: Option<String>) {
        *self.login.lock().unwrap() = browser.filter(|b| is_login_source(b));
        let mut inner = self.inner.lock().unwrap();
        inner.cache.clear();
        inner.login_gen += 1;
    }

    pub fn login_browser(&self) -> Option<String> {
        self.login.lock().unwrap().clone()
    }

    pub fn set_js_runtime(&self, js: Option<crate::jsruntime::JsRuntime>) {
        *self.js.lock().unwrap() = js;
    }

    pub fn js_runtime(&self) -> Option<crate::jsruntime::JsRuntime> {
        self.js.lock().unwrap().clone()
    }

    /// Checks that the browser login works: reads the user's watch history
    /// (`:ythistory`), which yt-dlp refuses without a signed-in account, and
    /// probes whether YouTube Premium audio (256 kbps, format 141/774) is offered.
    /// The error is explained in plain words.
    pub async fn check_login(&self) -> Result<LoginStatus, String> {
        let Some(source) = self.login_browser() else {
            return Err(strings::LOGIN_NOT_SET.into());
        };
        let file = source == crate::cookies::FILE_LOGIN;
        if file && !crate::cookies::imported() {
            return Err(strings::COOKIES_NOT_IMPORTED.into());
        }
        if self.fake {
            return Ok(LoginStatus {
                premium: Some(true),
            });
        }
        if self.js_runtime().is_none() {
            return Err(strings::JS_MISSING.into());
        }
        let history_json = self
            .run_login(
                &[
                    "--flat-playlist",
                    "-J",
                    "--no-warnings",
                    "--playlist-end",
                    "1",
                    ":ythistory",
                ],
                SEARCH_TIMEOUT,
                Login::Required,
            )
            .await
            .map_err(|e| explain_login_error(&e, file))?;

        // Probe whether YouTube Premium high-bitrate audio (format 141 / 774)
        // is offered on a universal official music video (fallback: first history entry).
        let probe_id = serde_json::from_str::<Value>(&history_json)
            .ok()
            .and_then(|v| {
                v.get("entries")?
                    .as_array()?
                    .first()?
                    .get("id")?
                    .as_str()
                    .filter(|id| shared::youtube::is_valid_video_id(id))
                    .map(String::from)
            })
            .unwrap_or_else(|| "dQw4w9WgXcQ".to_string());

        let probe = self
            .run_login(
                &[
                    "-J",
                    "--no-playlist",
                    "--no-warnings",
                    &watch_url(&probe_id),
                ],
                Duration::from_secs(20),
                Login::Required,
            )
            .await;

        let premium = probe.ok().and_then(|out| {
            let v: Value = serde_json::from_str(&out).ok()?;
            let formats = v.get("formats")?.as_array()?;
            let has_premium = formats.iter().any(|f| {
                matches!(
                    f.get("format_id").and_then(Value::as_str),
                    Some("141" | "774")
                )
            });
            Some(has_premium)
        });

        Ok(LoginStatus { premium })
    }

    /// Drops a cached URL (e.g. after mpv failed to play it).
    pub fn invalidate(&self, youtube_id: &str) {
        self.inner.lock().unwrap().cache.remove(youtube_id);
    }

    /// Resolves in the background so the URL is cached when needed.
    /// Cheap to call often: does nothing while the URL is cached or coming.
    pub fn prefetch(&self, youtube_id: &str) {
        {
            let mut inner = self.inner.lock().unwrap();
            let cached = inner
                .cache
                .get(youtube_id)
                .is_some_and(|(_, at)| at.elapsed() < CACHE_TTL);
            if cached
                || inner.inflight.contains_key(youtube_id)
                || !inner.queued.insert(youtube_id.to_string())
            {
                return;
            }
        }
        let me = self.clone();
        let id = youtube_id.to_string();
        tokio::spawn(async move {
            let result = me.stream_info_background(&id).await;
            me.inner.lock().unwrap().queued.remove(&id);
            if let Err(e) = result {
                tracing::debug!(id, "prefetch failed: {e}");
            }
        });
    }

    /// Like [`Self::stream_info`], but queued behind other background work.
    /// A song that has to play now joins (or overtakes) it instead of waiting.
    /// The URL is also checked, since YouTube sometimes hands out one that
    /// is refused: better to find out now than when the song should start.
    pub async fn stream_info_background(&self, youtube_id: &str) -> Result<StreamInfo, String> {
        let _permit = self.background.acquire().await;
        let info = self.stream_info(youtube_id).await?;
        if self.fake || !info.url.starts_with("https://") {
            return Ok(info);
        }
        let url = info.url.clone();
        let works = tokio::task::spawn_blocking(move || url_works(&url))
            .await
            .unwrap_or(true);
        if works {
            return Ok(info);
        }
        tracing::warn!(id = youtube_id, "stream URL is refused, resolving again");
        self.invalidate(youtube_id);
        self.stream_info(youtube_id).await
    }

    /// Direct audio stream URL for a video. Retries once on failure.
    pub async fn stream_url(&self, youtube_id: &str) -> Result<String, String> {
        self.stream_info(youtube_id).await.map(|s| s.url)
    }

    /// Stream URL plus duration. Cached for an hour and deduplicated, so a
    /// background duration lookup also warms the cache for playback.
    pub async fn stream_info(&self, youtube_id: &str) -> Result<StreamInfo, String> {
        let rx = {
            let mut inner = self.inner.lock().unwrap();
            if let Some((info, at)) = inner.cache.get(youtube_id) {
                if at.elapsed() < CACHE_TTL {
                    return Ok(info.clone());
                }
            }
            let (tx, rx) = oneshot::channel();
            match inner.inflight.get_mut(youtube_id) {
                Some(waiters) => {
                    waiters.push(tx);
                    Some(rx)
                }
                None => {
                    inner.inflight.insert(youtube_id.to_string(), vec![tx]);
                    let me = self.clone();
                    let id = youtube_id.to_string();
                    tokio::spawn(async move { me.resolve_and_notify(id).await });
                    Some(rx)
                }
            }
        };
        match rx {
            Some(rx) => rx
                .await
                .unwrap_or_else(|_| Err(strings::RESOLVE_FAILED.into())),
            None => Err(strings::RESOLVE_FAILED.into()),
        }
    }

    async fn resolve_and_notify(&self, id: String) {
        let started = Instant::now();
        let gen = self.inner.lock().unwrap().login_gen;
        let mut result = self.resolve_stream_once(&id).await;
        if let Err(e) = &result {
            tracing::warn!(id, "stream resolve failed, retrying: {e}");
            result = self.resolve_stream_once(&id).await;
        }
        match &result {
            Ok(_) => tracing::info!(
                id,
                ms = started.elapsed().as_millis() as u64,
                "stream resolved"
            ),
            Err(e) => tracing::warn!(id, "stream resolve failed: {e}"),
        }
        let waiters = {
            let mut inner = self.inner.lock().unwrap();
            if let (Ok(info), true) = (&result, inner.login_gen == gen) {
                inner
                    .cache
                    .insert(id.clone(), (info.clone(), Instant::now()));
                inner.cache.retain(|_, (_, at)| at.elapsed() < CACHE_TTL);
            }
            inner.inflight.remove(&id).unwrap_or_default()
        };
        for w in waiters {
            let _ = w.send(result.clone());
        }
    }

    async fn resolve_stream_once(&self, id: &str) -> Result<StreamInfo, String> {
        if self.fake {
            tokio::time::sleep(Duration::from_millis(300)).await;
            return Ok(StreamInfo {
                url: format!("fake://{id}"),
                duration_ms: None,
                video_url: None,
                audio_quality: Some(AudioQuality {
                    format_id: "251".into(),
                    codec: "opus".into(),
                    abr_kbps: Some(130),
                    premium: false,
                }),
            });
        }
        // One `-J` run yields the stream URLs and the duration.
        let out = self
            .run(
                &[
                    "-J",
                    "-f",
                    FORMAT,
                    "--no-playlist",
                    "--no-warnings",
                    &watch_url(id),
                ],
                STREAM_TIMEOUT,
            )
            .await?;
        let v: Value =
            serde_json::from_str(&out).map_err(|_| strings::RESOLVE_FAILED.to_string())?;
        let info = parse_stream_info(&v).ok_or_else(|| strings::RESOLVE_FAILED.to_string())?;
        if self.login_browser().is_some() {
            wait_until_served(&info.url).await;
            if let Some(video) = &info.video_url {
                wait_until_served(video).await;
            }
        }
        Ok(info)
    }

    /// Fast title lookup for a single video through YouTube's oEmbed endpoint
    /// (a few hundred ms instead of several seconds for yt-dlp). No duration.
    pub async fn quick_video(&self, id: &str) -> Result<TrackInfo, String> {
        if self.fake {
            return Err("fake".into());
        }
        let id = id.to_string();
        tokio::task::spawn_blocking(move || oembed_title(&id).map(|title| (id, title)))
            .await
            .map_err(|e| e.to_string())?
            .map(|(youtube_id, title)| TrackInfo {
                youtube_id,
                title,
                duration_ms: None,
            })
    }

    /// Resolves the tracks behind a (canonical) YouTube URL.
    pub async fn metadata(&self, url: &str) -> Result<Vec<TrackInfo>, String> {
        let parsed = parse_youtube_url(url).ok_or_else(|| strings::NOT_YOUTUBE.to_string())?;
        if self.yt_dlp.is_none() && self.fake {
            return Ok(fake_metadata(&parsed));
        }
        let gen = self.inner.lock().unwrap().login_gen;
        let json = match &parsed {
            YoutubeRef::Playlist(_) => {
                self.run(
                    &["--flat-playlist", "-J", "--no-warnings", url],
                    META_TIMEOUT,
                )
                .await?
            }
            YoutubeRef::Video(_) => {
                // Same format selection as playback, so the result also warms
                // the stream cache.
                self.run(
                    &["-J", "-f", FORMAT, "--no-playlist", "--no-warnings", url],
                    META_TIMEOUT,
                )
                .await?
            }
        };
        let v: Value =
            serde_json::from_str(&json).map_err(|_| strings::RESOLVE_FAILED.to_string())?;
        if let (YoutubeRef::Video(id), Some(info)) = (&parsed, parse_stream_info(&v)) {
            let mut inner = self.inner.lock().unwrap();
            if inner.login_gen == gen {
                inner.cache.insert(id.clone(), (info, Instant::now()));
            }
        }
        let tracks = parse_metadata(&v);
        if tracks.is_empty() {
            return Err(strings::NOTHING_FOUND.into());
        }
        Ok(tracks)
    }

    /// Searches YouTube for videos or playlists (titles, channels and
    /// durations only).
    pub async fn search(&self, query: &str, playlists: bool) -> Result<Vec<SearchHit>, String> {
        if self.yt_dlp.is_none() && self.fake {
            return Ok((0..5)
                .map(|i| SearchHit {
                    youtube_id: if playlists {
                        format!("PLfakesearch{i}")
                    } else {
                        format!("fakesearch{i}")
                    },
                    title: format!("{query} {}", i + 1),
                    channel: Some("Test".into()),
                    duration_ms: (!playlists).then_some(FAKE_DURATION_MS),
                    playlist: playlists,
                    thumb_id: None,
                    count: playlists.then_some(3),
                })
                .collect());
        }
        let target = if playlists {
            // YouTube's own results page with the "playlists only" filter.
            format!(
                "https://www.youtube.com/results?search_query={}&sp=EgIQAw%253D%253D",
                url_encode(query)
            )
        } else {
            format!("ytsearch{SEARCH_RESULTS}:{query}")
        };
        let end = SEARCH_RESULTS.to_string();
        let args = [
            "--flat-playlist",
            "-J",
            "--no-warnings",
            "--playlist-end",
            &end,
            &target,
        ];
        // yt-dlp does not report how many songs a playlist has; the results
        // page does, so it is read alongside (and only decorates the hits).
        let counts = playlists.then(|| {
            let url = format!("{target}&hl=en");
            tokio::task::spawn_blocking(move || playlist_counts(&url))
        });
        // Search runs without the YouTube login so results stay unpersonalized
        // and SyncTube queries are not tied to the user's YouTube account history.
        let json = self.run_login(&args, SEARCH_TIMEOUT, Login::Off).await?;
        let v: Value =
            serde_json::from_str(&json).map_err(|_| strings::SEARCH_FAILED.to_string())?;
        if !playlists {
            return Ok(parse_search(&v));
        }
        let mut hits = parse_playlist_search(&v);
        let counts = match counts {
            Some(task) => task.await.unwrap_or_default(),
            None => HashMap::new(),
        };
        for h in &mut hits {
            h.count = counts.get(&h.youtube_id).copied();
        }
        Ok(hits)
    }

    /// YouTube's mix for a song: similar songs, the song itself first.
    /// Waits behind other background work.
    pub async fn mix(&self, youtube_id: &str) -> Result<Vec<SearchHit>, String> {
        if !shared::youtube::is_valid_video_id(youtube_id) {
            return Err(strings::RESOLVE_FAILED.into());
        }
        if self.yt_dlp.is_none() && self.fake {
            let base = youtube_id.bytes().map(usize::from).sum::<usize>() % 1000;
            return Ok((0..5)
                .map(|i| SearchHit {
                    youtube_id: format!("mix{:08}", base * 10 + i),
                    title: format!("Slična pesma {base}-{}", i + 1),
                    channel: Some("Test".into()),
                    duration_ms: Some(3 * 60_000),
                    playlist: false,
                    thumb_id: None,
                    count: None,
                })
                .collect());
        }
        let _permit = self.background.acquire().await;
        // Mixes run without the YouTube login so recommendations and radio are
        // driven strictly by local SyncTube history, not the user's YouTube account.
        let json = self
            .run_login(
                &[
                    "--flat-playlist",
                    "-J",
                    "--no-warnings",
                    "--playlist-end",
                    &MIX_SONGS.to_string(),
                    &format!("{}&list=RD{youtube_id}", watch_url(youtube_id)),
                ],
                SEARCH_TIMEOUT,
                Login::Off,
            )
            .await?;
        let v: Value =
            serde_json::from_str(&json).map_err(|_| strings::SEARCH_FAILED.to_string())?;
        Ok(parse_search(&v))
    }

    /// `yt-dlp --version`.
    pub async fn version(&self) -> Option<String> {
        self.run_login(&["--version"], Duration::from_secs(30), Login::Off)
            .await
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
    }

    /// `yt-dlp -U` (self-update). Returns the tool output.
    pub async fn self_update(&self) -> Result<String, String> {
        self.run_login(&["-U"], Duration::from_secs(180), Login::Off)
            .await
    }

    /// Runs yt-dlp with the browser login when one is set. If the login
    /// cannot be read (browser closed its cookie store, not signed in on
    /// this browser...), the run is repeated without it, so songs that need
    /// no login still play.
    async fn run(&self, args: &[&str], timeout: Duration) -> Result<String, String> {
        self.run_login(args, timeout, Login::Auto).await
    }

    async fn run_login(
        &self,
        args: &[&str],
        timeout: Duration,
        login: Login,
    ) -> Result<String, String> {
        let browser = match login {
            Login::Off => None,
            Login::Auto | Login::Required => self.login_browser(),
        };
        let Some(browser) = browser else {
            return self.run_raw(args, timeout).await;
        };
        // The imported file: a private copy per run (see `cookies`); none
        // imported yet, so the run goes without a login.
        let copy = if browser == crate::cookies::FILE_LOGIN {
            match crate::cookies::RunCopy::new() {
                Some(c) => Some(c),
                None => return self.run_raw(args, timeout).await,
            }
        } else {
            None
        };
        let copy_path = copy
            .as_ref()
            .map(|c| c.path().to_string_lossy().into_owned());
        let mut with = match &copy_path {
            Some(p) => vec!["--cookies", p.as_str()],
            None => vec!["--cookies-from-browser", browser.as_str()],
        };
        // Never add resolved songs to the user's YouTube watch history, even if
        // a global yt-dlp config enables --mark-watched.
        with.push("--no-mark-watched");
        // Signed in, YouTube's streams need its JavaScript challenges solved.
        let js = self.js_runtime().map(|rt| rt.arg());
        if let Some(js) = &js {
            with.extend(["--js-runtimes", js.as_str()]);
        }
        with.extend_from_slice(args);
        let result = self.run_raw(&with, timeout).await;
        if let Some(c) = copy {
            c.finish();
        }
        match result {
            Err(e) if login == Login::Auto && (is_login_error(&e) || is_no_streams(&e)) => {
                tracing::warn!(browser, "YouTube login unusable, running without it: {e}");
                self.run_raw(args, timeout).await
            }
            r => r,
        }
    }

    async fn run_raw(&self, args: &[&str], timeout: Duration) -> Result<String, String> {
        let path = self
            .yt_dlp
            .as_ref()
            .ok_or_else(|| strings::YTDLP_MISSING.to_string())?;
        let mut cmd = crate::proc::command(path);
        cmd.args(args);
        let child = cmd.spawn().map_err(|e| format!("yt-dlp: {e}"))?;
        crate::proc::bind_to_job(&child);
        let out = tokio::time::timeout(timeout, child.wait_with_output())
            .await
            .map_err(|_| strings::RESOLVE_TIMEOUT.to_string())?
            .map_err(|e| format!("yt-dlp: {e}"))?;
        if out.status.success() {
            Ok(String::from_utf8_lossy(&out.stdout).into_owned())
        } else {
            let err = String::from_utf8_lossy(&out.stderr);
            let line = err
                .lines()
                .rev()
                .find(|l| l.contains("ERROR"))
                .unwrap_or_else(|| err.lines().last().unwrap_or(""))
                .trim()
                .to_string();
            Err(if line.is_empty() {
                strings::RESOLVE_FAILED.to_string()
            } else {
                line
            })
        }
    }
}

/// A yt-dlp error about reading the browser's cookies, not about the video
/// (YouTube's own errors, such as "use --cookies-from-browser", carry the
/// extractor's `[youtube]` tag).
fn is_login_error(e: &str) -> bool {
    let e = e.to_ascii_lowercase();
    !e.contains("[youtube")
        && ["cookie", "decrypt", "dpapi", "keyring"]
            .iter()
            .any(|w| e.contains(w))
}

/// YouTube offered no audio or video at all (signed in without a working
/// JavaScript runtime it offers only thumbnails).
fn is_no_streams(e: &str) -> bool {
    e.contains("Requested format is not available") || e.contains("Only images are available")
}

/// A failed login check in plain words, with yt-dlp's own line after it.
/// `file`: the login comes from the imported cookies file.
fn explain_login_error(e: &str, file: bool) -> String {
    let lower = e.to_ascii_lowercase();
    let why = if is_login_error(e) {
        if file {
            strings::COOKIES_UNREADABLE
        } else {
            strings::LOGIN_UNREADABLE
        }
    } else if lower.contains("login") || lower.contains("sign in") {
        if file {
            strings::COOKIES_EXPIRED
        } else {
            strings::LOGIN_SIGNED_OUT
        }
    } else {
        return e.to_string();
    };
    format!("{why}\n\n{e}")
}

/// Signed in (with a JavaScript runtime) yt-dlp uses YouTube's TV client,
/// whose stream URLs are refused (403) for a second or two after they are
/// handed out. Waits until the URL is served, for up to a few seconds;
/// mpv given the URL at once would fail to load the song.
async fn wait_until_served(url: &str) {
    if !url.starts_with("https://") {
        return;
    }
    for _ in 0..8 {
        let u = url.to_string();
        let works = tokio::task::spawn_blocking(move || url_works(&u))
            .await
            .unwrap_or(true);
        if works {
            return;
        }
        tokio::time::sleep(Duration::from_millis(750)).await;
    }
}

/// Asks for the first two bytes. Only a clear refusal (4xx) counts as
/// broken; a network hiccup does not.
fn url_works(url: &str) -> bool {
    let agent = ureq::Agent::config_builder()
        .timeout_global(Some(OEMBED_TIMEOUT))
        .build()
        .new_agent();
    let r = agent.get(url).header("Range", "bytes=0-1").call();
    !matches!(r, Err(ureq::Error::StatusCode(c)) if (400..500).contains(&c))
}

/// Song counts of the playlists on a YouTube results page, by playlist id.
/// Empty when the page cannot be read.
fn playlist_counts(url: &str) -> HashMap<String, usize> {
    let agent = ureq::Agent::config_builder()
        .timeout_global(Some(COUNTS_TIMEOUT))
        .user_agent(BROWSER_UA)
        .build()
        .new_agent();
    let body = agent
        .get(url)
        .header("Accept-Language", "en-US,en")
        .header("Cookie", "SOCS=CAI")
        .call()
        .ok()
        .and_then(|mut r| {
            r.body_mut()
                .with_config()
                .limit(8 * 1024 * 1024)
                .read_to_string()
                .ok()
        });
    match body {
        Some(html) => parse_playlist_counts(&html),
        None => {
            tracing::debug!("playlist counts: results page not readable");
            HashMap::new()
        }
    }
}

/// Reads the "191 videos" badges out of a results page (English).
pub fn parse_playlist_counts(html: &str) -> HashMap<String, usize> {
    const START: &str = "ytInitialData = ";
    fn count_in(v: &Value) -> Option<usize> {
        match v {
            Value::String(s) => {
                let (n, unit) = s.split_once(' ')?;
                if !matches!(
                    unit,
                    "video" | "videos" | "song" | "songs" | "episode" | "episodes"
                ) {
                    return None;
                }
                let digits: String = n.chars().filter(|c| !matches!(c, ',' | '.')).collect();
                digits.parse().ok()
            }
            Value::Array(a) => a.iter().find_map(count_in),
            Value::Object(o) => o.values().find_map(count_in),
            _ => None,
        }
    }
    fn walk(v: &Value, out: &mut HashMap<String, usize>) {
        match v {
            Value::Array(a) => a.iter().for_each(|v| walk(v, out)),
            Value::Object(o) => {
                if let Some(lockup) = o.get("lockupViewModel") {
                    let id = lockup.get("contentId").and_then(Value::as_str);
                    if let (Some(id), Some(n)) = (id, count_in(lockup)) {
                        out.insert(id.to_string(), n);
                    }
                    return;
                }
                o.values().for_each(|v| walk(v, out));
            }
            _ => {}
        }
    }
    let mut out = HashMap::new();
    let Some(at) = html.find(START) else {
        return out;
    };
    let first = serde_json::Deserializer::from_str(&html[at + START.len()..])
        .into_iter::<Value>()
        .next();
    if let Some(Ok(data)) = first {
        walk(&data, &mut out);
    }
    out
}

fn oembed_title(id: &str) -> Result<String, String> {
    let agent = ureq::Agent::config_builder()
        .timeout_global(Some(OEMBED_TIMEOUT))
        .user_agent("SyncTube")
        .build()
        .new_agent();
    let url = format!(
        "https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D{id}"
    );
    let body = agent
        .get(&url)
        .call()
        .map_err(|e| e.to_string())?
        .body_mut()
        .read_to_string()
        .map_err(|e| e.to_string())?;
    let v: Value = serde_json::from_str(&body).map_err(|e| e.to_string())?;
    v.get("title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|t| !t.is_empty())
        .map(String::from)
        .ok_or_else(|| "no title".into())
}

/// Parses `yt-dlp -J -f <FORMAT>` output: either one format (its URL at the
/// top level) or a video+audio pair in `requested_formats`.
pub fn parse_stream_info(v: &Value) -> Option<StreamInfo> {
    let http = |f: &Value| -> Option<String> {
        f.get("url")
            .and_then(Value::as_str)
            .filter(|u| u.starts_with("http"))
            .map(String::from)
    };
    let codec = |f: &Value, k: &str| f.get(k).and_then(Value::as_str).unwrap_or("").to_string();
    let pair = v.get("requested_formats").and_then(Value::as_array);
    let audio_fmt = pair.and_then(|p| {
        p.iter()
            .find(|f| codec(f, "vcodec") == "none" && codec(f, "acodec") != "none")
    });
    let audio = audio_fmt.and_then(http);
    let video_url = pair.and_then(|p| {
        p.iter()
            .find(|f| {
                codec(f, "acodec") == "none" && !matches!(codec(f, "vcodec").as_str(), "" | "none")
            })
            .and_then(http)
    });
    let quality_src = audio_fmt.unwrap_or(v);
    let audio_quality = parse_audio_quality(quality_src);
    let url = audio.or_else(|| http(v))?;
    Some(StreamInfo {
        url,
        duration_ms: duration_ms(v),
        video_url,
        audio_quality,
    })
}

fn parse_audio_quality(f: &Value) -> Option<AudioQuality> {
    let format_id = f
        .get("format_id")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();
    let codec = f
        .get("acodec")
        .and_then(Value::as_str)
        .filter(|c| !matches!(*c, "" | "none"))
        .unwrap_or("")
        .to_string();
    let abr_kbps = f
        .get("abr")
        .or_else(|| f.get("tbr"))
        .and_then(Value::as_f64)
        .filter(|b| *b > 0.0)
        .map(|b| b.round() as u32);
    let premium = matches!(format_id.as_str(), "141" | "774");
    if format_id.is_empty() && codec.is_empty() && abr_kbps.is_none() {
        return None;
    }
    Some(AudioQuality {
        format_id,
        codec,
        abr_kbps,
        premium,
    })
}

fn duration_ms(v: &Value) -> Option<u64> {
    v.get("duration")
        .and_then(Value::as_f64)
        .filter(|d| *d > 0.0)
        .map(|d| (d * 1000.0) as u64)
}

/// Parses `yt-dlp -J` (video) or `--flat-playlist -J` (playlist) output.
pub fn parse_metadata(v: &Value) -> Vec<TrackInfo> {
    let one = |e: &Value| -> Option<TrackInfo> {
        let id = e.get("id")?.as_str()?;
        if !shared::youtube::is_valid_video_id(id) {
            return None;
        }
        let title = e
            .get("title")
            .and_then(Value::as_str)
            .unwrap_or(id)
            .to_string();
        // Deleted/private playlist entries have placeholder titles.
        if title == "[Deleted video]" || title == "[Private video]" {
            return None;
        }
        Some(TrackInfo {
            youtube_id: id.to_string(),
            title,
            duration_ms: duration_ms(e),
        })
    };
    match v.get("entries").and_then(Value::as_array) {
        Some(entries) => entries
            .iter()
            .filter_map(one)
            .take(shared::limits::MAX_QUEUE)
            .collect(),
        None => one(v).into_iter().collect(),
    }
}

/// Parses `yt-dlp --flat-playlist -J ytsearchN:...` output.
pub fn parse_search(v: &Value) -> Vec<SearchHit> {
    let Some(entries) = v.get("entries").and_then(Value::as_array) else {
        return Vec::new();
    };
    entries
        .iter()
        .filter_map(|e| {
            let id = e.get("id")?.as_str()?;
            if !shared::youtube::is_valid_video_id(id) {
                return None;
            }
            // Live streams never end, so they cannot be queued.
            let live = e.get("live_status").and_then(Value::as_str);
            if matches!(live, Some("is_live" | "is_upcoming")) {
                return None;
            }
            let title = e.get("title")?.as_str()?.trim();
            if title.is_empty() {
                return None;
            }
            let channel = ["channel", "uploader"]
                .iter()
                .find_map(|k| e.get(*k).and_then(Value::as_str))
                .map(str::trim)
                .filter(|c| !c.is_empty())
                .map(String::from);
            Some(SearchHit {
                youtube_id: id.to_string(),
                title: title.to_string(),
                channel,
                duration_ms: duration_ms(e),
                playlist: false,
                thumb_id: Some(id.to_string()),
                count: None,
            })
        })
        .collect()
}

/// Parses `yt-dlp --flat-playlist -J` output of a playlist-filtered
/// results page.
pub fn parse_playlist_search(v: &Value) -> Vec<SearchHit> {
    let Some(entries) = v.get("entries").and_then(Value::as_array) else {
        return Vec::new();
    };
    entries
        .iter()
        .filter_map(|e| {
            let url = e.get("url").and_then(Value::as_str).unwrap_or("");
            let Some(YoutubeRef::Playlist(id)) = parse_youtube_url(url) else {
                return None;
            };
            let title = e.get("title")?.as_str()?.trim();
            if title.is_empty() {
                return None;
            }
            let channel = ["channel", "uploader"]
                .iter()
                .find_map(|k| e.get(*k).and_then(Value::as_str))
                .map(str::trim)
                .filter(|c| !c.is_empty())
                .map(String::from);
            let thumb_id = e
                .get("thumbnails")
                .and_then(Value::as_array)
                .and_then(|t| t.iter().find_map(|t| t.get("url")?.as_str()))
                .and_then(thumb_video_id);
            Some(SearchHit {
                youtube_id: id,
                title: title.to_string(),
                channel,
                duration_ms: None,
                playlist: true,
                thumb_id,
                count: None,
            })
        })
        .collect()
}

/// `https://i.ytimg.com/vi/<id>/hq720.jpg?...` → `<id>`.
fn thumb_video_id(url: &str) -> Option<String> {
    let rest = url.split("/vi/").nth(1)?;
    let id = rest.split('/').next()?;
    shared::youtube::is_valid_video_id(id).then(|| id.to_string())
}

/// Percent-encodes a search query for a URL.
fn url_encode(s: &str) -> String {
    let mut out = String::with_capacity(s.len() * 3);
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            b' ' => out.push('+'),
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

fn fake_metadata(r: &YoutubeRef) -> Vec<TrackInfo> {
    match r {
        YoutubeRef::Video(id) => vec![TrackInfo {
            youtube_id: id.clone(),
            title: format!("Test pesma {id}"),
            duration_ms: Some(FAKE_DURATION_MS),
        }],
        YoutubeRef::Playlist(_) => (0..3)
            .map(|i| TrackInfo {
                youtube_id: format!("fakeplayli{i}"),
                title: format!("Test pesma {}", i + 1),
                duration_ms: Some(FAKE_DURATION_MS),
            })
            .collect(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn login_errors_are_told_from_video_errors() {
        assert!(is_login_error(
            "ERROR: Could not copy Chrome cookie database. See https://github.com/yt-dlp/yt-dlp/issues/7271 for more info"
        ));
        assert!(is_login_error("ERROR: Failed to decrypt with DPAPI."));
        assert!(is_login_error(
            r"ERROR: could not find firefox cookies database in C:\Users\x\AppData\Roaming\Mozilla\Firefox\Profiles"
        ));
        assert!(!is_login_error(
            "ERROR: [youtube] 009TYjeOgJg: Sign in to confirm your age. Use --cookies-from-browser or --cookies for the authentication."
        ));
        assert!(!is_login_error("ERROR: [youtube] abc: Video unavailable"));
    }

    /// Needs the network, yt-dlp in the app's bin dir and Node.js.
    #[tokio::test]
    #[ignore]
    async fn tv_stream_urls_are_served_after_waiting() {
        let ytdlp = crate::paths::bin_dir().join(crate::paths::YTDLP_EXE);
        let out = std::process::Command::new(ytdlp)
            .args(["--js-runtimes", "node", "-f", "251/ba", "-g"])
            .arg(watch_url("oqM-ETr-MxA"))
            .output()
            .unwrap();
        let url = String::from_utf8(out.stdout).unwrap().trim().to_string();
        assert!(url.contains("c=TVHTML5"), "{url}");
        let started = Instant::now();
        wait_until_served(&url).await;
        let u = url.clone();
        let works = tokio::task::spawn_blocking(move || url_works(&u))
            .await
            .unwrap();
        eprintln!("served after {:?}", started.elapsed());
        assert!(works);
    }

    #[test]
    fn no_streams_error_is_recognised() {
        assert!(is_no_streams(
            "ERROR: [youtube] 009TYjeOgJg: Requested format is not available. Use --list-formats"
        ));
        assert!(!is_no_streams("ERROR: [youtube] abc: Video unavailable"));
    }

    #[test]
    fn login_check_errors_are_explained() {
        let e = explain_login_error("ERROR: Could not copy Chrome cookie database.", false);
        assert!(e.starts_with(strings::LOGIN_UNREADABLE));
        let signed_out =
            "ERROR: [youtube:history] Login details are needed to download this content.";
        assert!(explain_login_error(signed_out, false).starts_with(strings::LOGIN_SIGNED_OUT));
        assert!(explain_login_error(signed_out, true).starts_with(strings::COOKIES_EXPIRED));
        assert_eq!(explain_login_error("timeout", true), "timeout");
    }

    #[test]
    fn login_change_drops_cached_urls() {
        let r = Resolver::new(None, true);
        let info = StreamInfo {
            url: "https://x".into(),
            duration_ms: None,
            video_url: None,
            audio_quality: None,
        };
        r.inner
            .lock()
            .unwrap()
            .cache
            .insert("a".into(), (info, Instant::now()));
        r.set_login_browser(Some("firefox".into()));
        let inner = r.inner.lock().unwrap();
        assert!(inner.cache.is_empty());
        assert_eq!(inner.login_gen, 1);
    }

    #[test]
    fn login_browser_is_checked_and_shared() {
        let r = Resolver::new(None, true);
        let clone = r.clone();
        r.set_login_browser(Some("firefox".into()));
        assert_eq!(clone.login_browser().as_deref(), Some("firefox"));
        r.set_login_browser(Some("netscape".into()));
        assert_eq!(clone.login_browser(), None);
        r.set_login_browser(Some(crate::cookies::FILE_LOGIN.into()));
        assert_eq!(clone.login_browser().as_deref(), Some("file"));
        assert_eq!(is_login_source("brave"), !cfg!(windows));
    }

    #[test]
    fn parses_single_video_json() {
        let v: Value = serde_json::from_str(
            r#"{"id":"dQw4w9WgXcQ","title":"Rick","duration":213.0,"formats":[]}"#,
        )
        .unwrap();
        let t = parse_metadata(&v);
        assert_eq!(t.len(), 1);
        assert_eq!(t[0].duration_ms, Some(213_000));
    }

    #[test]
    fn parses_flat_playlist_json() {
        let v: Value = serde_json::from_str(
            r#"{"_type":"playlist","entries":[
                {"id":"aaaaaaaaaaa","title":"A","duration":10},
                {"id":"bbbbbbbbbbb","title":"[Deleted video]","duration":null},
                {"id":"bad","title":"x"},
                {"id":"ccccccccccc","title":"C","duration":null}]}"#,
        )
        .unwrap();
        let t = parse_metadata(&v);
        assert_eq!(t.len(), 2);
        assert_eq!(t[0].duration_ms, Some(10_000));
        assert_eq!(t[1].duration_ms, None);
    }

    #[test]
    fn parses_search_json() {
        let v: Value = serde_json::from_str(
            r#"{"_type":"playlist","entries":[
                {"id":"1kHwMPKjDe0","title":"RASTA - MATEMATIKA","duration":201.0,"channel":"Balkaton"},
                {"id":"liveliveliv","title":"Radio","duration":null,"live_status":"is_live"},
                {"id":"bad","title":"x"},
                {"id":"KOGOPKRQ_qU","title":"Tekst","uploader":"Dj"}]}"#,
        )
        .unwrap();
        let hits = parse_search(&v);
        assert_eq!(hits.len(), 2);
        assert_eq!(hits[0].channel.as_deref(), Some("Balkaton"));
        assert_eq!(hits[0].duration_ms, Some(201_000));
        assert_eq!(hits[1].channel.as_deref(), Some("Dj"));
        assert_eq!(hits[1].duration_ms, None);
        assert!(parse_search(&serde_json::json!({})).is_empty());
    }

    #[test]
    fn parses_playlist_search_json() {
        let v: Value = serde_json::from_str(
            r#"{"_type":"playlist","entries":[
                {"title":"BALKAN HITS","channel":"Balkan Music","ie_key":"YoutubeTab",
                 "id":"PLToeUUa9hjL2FrcLwjcqOM5g69G3gqnpQ",
                 "url":"https://www.youtube.com/playlist?list=PLToeUUa9hjL2FrcLwjcqOM5g69G3gqnpQ",
                 "thumbnails":[{"url":"https://i.ytimg.com/vi/doedUH-xATc/hq720.jpg?sqp=x"}]},
                {"title":"A video","id":"dQw4w9WgXcQ","url":"https://www.youtube.com/watch?v=dQw4w9WgXcQ"},
                {"title":"","url":"https://www.youtube.com/playlist?list=PLxNwmlAj-awdk7n0Bd28CSY4_O1yqsLY2"}]}"#,
        )
        .unwrap();
        let hits = parse_playlist_search(&v);
        assert_eq!(hits.len(), 1);
        assert!(hits[0].playlist);
        assert_eq!(hits[0].youtube_id, "PLToeUUa9hjL2FrcLwjcqOM5g69G3gqnpQ");
        assert_eq!(hits[0].thumb_id.as_deref(), Some("doedUH-xATc"));
        assert_eq!(hits[0].channel.as_deref(), Some("Balkan Music"));
        assert!(hits[0]
            .url()
            .ends_with("list=PLToeUUa9hjL2FrcLwjcqOM5g69G3gqnpQ"));
        assert_eq!(hits[0].count, None);
        let html = r#"<script>var ytInitialData = {"contents":[
            {"lockupViewModel":{"contentImage":{"badge":{"text":"1,191 videos"}},
              "contentId":"PLToeUUa9hjL2FrcLwjcqOM5g69G3gqnpQ"}},
            {"lockupViewModel":{"contentId":"PLnocount","metadata":{"text":"2 days ago"}}},
            {"lockupViewModel":{"contentId":"PLone","x":[{"text":"1 video"}]}}]};</script>"#;
        let counts = parse_playlist_counts(html);
        assert_eq!(counts.len(), 2);
        assert_eq!(counts["PLToeUUa9hjL2FrcLwjcqOM5g69G3gqnpQ"], 1191);
        assert_eq!(counts["PLone"], 1);
        assert!(parse_playlist_counts("nothing here").is_empty());
        assert_eq!(url_encode("ceca & 2026"), "ceca+%26+2026");
        assert_eq!(url_encode("đ"), "%C4%91");
    }

    #[test]
    fn parses_stream_info_json() {
        let v: Value = serde_json::from_str(
            r#"{"id":"dQw4w9WgXcQ","duration":213,"format_id":"251","url":"https://rr1.googlevideo.com/x"}"#,
        )
        .unwrap();
        let s = parse_stream_info(&v).unwrap();
        assert_eq!(s.url, "https://rr1.googlevideo.com/x");
        assert_eq!(s.duration_ms, Some(213_000));
        assert_eq!(s.video_url, None);
        let v: Value = serde_json::from_str(r#"{"id":"dQw4w9WgXcQ"}"#).unwrap();
        assert!(parse_stream_info(&v).is_none());
        let v: Value = serde_json::from_str(
            r#"{"id":"dQw4w9WgXcQ","duration":213,"format_id":"137+141","requested_formats":[
                {"format_id":"137","vcodec":"avc1.640028","acodec":"none","url":"https://v.googlevideo.com/video"},
                {"format_id":"141","vcodec":"none","acodec":"mp4a.40.2","abr":256.2,"url":"https://v.googlevideo.com/audio"}]}"#,
        )
        .unwrap();
        let s = parse_stream_info(&v).unwrap();
        assert_eq!(s.url, "https://v.googlevideo.com/audio");
        assert_eq!(
            s.video_url.as_deref(),
            Some("https://v.googlevideo.com/video")
        );
        let q = s.audio_quality.unwrap();
        assert!(q.premium);
        assert_eq!(q.label(), "Premium · 256 kbps");
    }
}
