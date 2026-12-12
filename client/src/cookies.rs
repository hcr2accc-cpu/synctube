//! YouTube login from a `cookies.txt` file (Netscape format).
//!
//! On Windows, Chromium browsers (Chrome, Edge, Brave, Opera, Vivaldi) lock
//! their cookie database while open and encrypt it with app-bound keys that
//! yt-dlp cannot read. Their users export the YouTube cookies with a browser
//! extension (such as "Get cookies.txt LOCALLY") instead; the app imports
//! that file once and runs yt-dlp with `--cookies`.
//!
//! yt-dlp rewrites its `--cookies` file when it exits (with the cookies
//! YouTube rotated meanwhile). Several runs at once on one file would undo
//! each other's writes, a run that began before an import would put the old
//! login back, and a run on a missing file would create one. So every run
//! gets its own copy ([`RunCopy`]); afterwards the copy replaces the
//! imported file only if that is still the same import and the copy still
//! holds a signed-in session.

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;
use std::time::SystemTime;

use crate::strings;

/// Login source id (next to the browser names) for the imported file.
pub const FILE_LOGIN: &str = "file";

/// Chrome Web Store page for the recommended open-source cookie exporter.
pub const EXTENSION_URL: &str =
    "https://chromewebstore.google.com/detail/get-cookies-txt-locally/cclelndahbckbenkjhflpdbgdldlbecc";

/// YouTube home page (used by the guided login wizard).
pub const YOUTUBE_URL: &str = "https://www.youtube.com";

/// Cookies that only a signed-in YouTube/Google session has.
const LOGIN_COOKIES: &[&str] = &[
    "SAPISID",
    "__Secure-1PAPISID",
    "__Secure-3PAPISID",
    "LOGIN_INFO",
];

/// Where the imported cookies are kept.
pub fn stored_path() -> PathBuf {
    crate::paths::app_dir().join("youtube-cookies.txt")
}

/// Serializes changes to the imported file (import, removal, write-back).
static LOCK: Mutex<()> = Mutex::new(());
/// Bumped by every import and removal.
static GENERATION: AtomicU64 = AtomicU64::new(0);
/// Names the per-run copies apart.
static RUNS: AtomicU64 = AtomicU64::new(0);

/// Run copies and temporary files all start with this, so a sweep finds
/// every file that holds the login besides the imported one.
const RUN_PREFIX: &str = "youtube-cookies.run-";
/// No yt-dlp run lasts this long (the longest timeout is 3 minutes); older
/// run files were left by a cancelled run's yt-dlp (its PyInstaller child
/// outlives the killed launcher and saves the copy again) or a crash.
const STALE_AFTER: std::time::Duration = std::time::Duration::from_secs(10 * 60);

/// A fresh file name next to `master`, unique across processes.
fn scratch_path(master: &Path, kind: &str) -> PathBuf {
    let n = RUNS.fetch_add(1, Ordering::Relaxed);
    master.with_file_name(format!("{RUN_PREFIX}{kind}-{}-{n}.txt", std::process::id()))
}

/// Writes `content` to `dest` through a temporary file and a rename.
fn replace_file(dest: &Path, content: &str) -> std::io::Result<()> {
    let tmp = scratch_path(dest, "tmp");
    let result = std::fs::write(&tmp, content).and_then(|()| std::fs::rename(&tmp, dest));
    if result.is_err() {
        let _ = std::fs::remove_file(&tmp);
    }
    result
}

/// A private copy of the imported cookies for one yt-dlp run.
pub struct RunCopy {
    path: PathBuf,
    master: PathBuf,
    generation: u64,
    /// The imported file as copied: another process (a second SyncTube, the
    /// CLI) may import meanwhile, which `generation` cannot see.
    original: Vec<u8>,
}

impl RunCopy {
    /// Copies the imported cookies for a run; `None` when nothing is
    /// imported (the run then goes without a login).
    pub fn new() -> Option<Self> {
        Self::of(&stored_path())
    }

    fn of(master: &Path) -> Option<Self> {
        let _guard = LOCK.lock().unwrap_or_else(|e| e.into_inner());
        sweep(master, Some(STALE_AFTER));
        let original = std::fs::read(master).ok()?;
        let path = scratch_path(master, "copy");
        std::fs::write(&path, &original).ok()?;
        Some(Self {
            path,
            master: master.to_path_buf(),
            generation: GENERATION.load(Ordering::SeqCst),
            original,
        })
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    /// After the run: keeps the cookies yt-dlp saved (YouTube rotates them)
    /// when the imported file is still the one this copy came from and the
    /// copy still holds a signed-in session. The copy is removed either way.
    pub fn finish(self) {
        let _guard = LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let same_import = GENERATION.load(Ordering::SeqCst) == self.generation
            && std::fs::read(&self.master).is_ok_and(|now| now == self.original);
        if same_import {
            let saved = std::fs::read(&self.path).unwrap_or_default();
            if let Ok((kept, _)) = youtube_only(&String::from_utf8_lossy(&saved)) {
                if kept.as_bytes() != self.original.as_slice() {
                    let _ = replace_file(&self.master, &kept);
                }
            }
        }
        // `Drop` removes the copy.
    }
}

impl Drop for RunCopy {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.path);
    }
}

/// Removes run files left behind by a crash or a cancelled run (they hold
/// the login). Run files of a moment ago may belong to another running
/// SyncTube, so only stale ones go.
pub fn clean_up() {
    sweep(&stored_path(), Some(STALE_AFTER));
}

/// Removes the run files next to `master`: all of them, or those older
/// than `older_than`.
fn sweep(master: &Path, older_than: Option<std::time::Duration>) {
    let Some(dir) = master.parent() else { return };
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for e in entries.filter_map(Result::ok) {
        if !e.file_name().to_string_lossy().starts_with(RUN_PREFIX) {
            continue;
        }
        let stale = older_than.is_none_or(|age| {
            e.metadata()
                .and_then(|m| m.modified())
                .is_ok_and(|t| t.elapsed().is_ok_and(|e| e > age))
        });
        if stale {
            let _ = std::fs::remove_file(e.path());
        }
    }
}

/// Whether a cookies file was imported.
pub fn imported() -> bool {
    stored_path().is_file()
}

/// The user's Downloads folder, where browser extensions save the export.
pub fn downloads_dir() -> Option<PathBuf> {
    #[cfg(not(windows))]
    if let Some(d) = std::env::var_os("XDG_DOWNLOAD_DIR").map(PathBuf::from) {
        if d.is_absolute() {
            return Some(d);
        }
    }
    let home = if cfg!(windows) {
        std::env::var_os("USERPROFILE")
    } else {
        std::env::var_os("HOME")
    }?;
    Some(PathBuf::from(home).join("Downloads"))
}

/// Finds the newest cookies export (`*cookies*.txt`) in `dir`, along with its
/// last-modified timestamp.
pub fn newest_export(dir: &Path) -> Option<(SystemTime, PathBuf)> {
    std::fs::read_dir(dir)
        .ok()?
        .filter_map(Result::ok)
        .filter(|e| {
            let name = e.file_name().to_string_lossy().to_lowercase();
            name.contains("cookies") && name.ends_with(".txt")
        })
        .filter_map(|e| {
            let m = e.metadata().ok()?;
            m.is_file()
                .then(|| (m.modified().unwrap_or(SystemTime::UNIX_EPOCH), e.path()))
        })
        .max_by_key(|f| f.0)
}

/// Imports the newest cookies export (`*cookies*.txt`) from `dir`. Older
/// exports are not tried: they may hold an expired login.
pub fn import_newest(dir: &Path) -> Result<usize, String> {
    import_newest_opt_delete(dir, false)
}

/// Like [`import_newest`], optionally deleting the source file from `dir`
/// once the YouTube cookies are safely imported.
pub fn import_newest_opt_delete(dir: &Path, delete_src: bool) -> Result<usize, String> {
    let newest = newest_export(dir).ok_or_else(|| strings::COOKIES_NOT_FOUND.to_string())?;
    import_and_maybe_delete(&newest.1, delete_src)
}

/// Imports a cookies export and optionally removes the source file on success.
pub fn import_and_maybe_delete(src: &Path, delete_src: bool) -> Result<usize, String> {
    let count = import(src)?;
    if delete_src && src != stored_path() {
        let _ = std::fs::remove_file(src);
    }
    Ok(count)
}

/// Whether Firefox has a profile directory on this computer (so the UI can
/// recommend Firefox as a one-click login source).
pub fn has_firefox_profile() -> bool {
    #[cfg(windows)]
    {
        std::env::var_os("APPDATA")
            .map(|d| {
                PathBuf::from(d)
                    .join("Mozilla")
                    .join("Firefox")
                    .join("Profiles")
            })
            .is_some_and(|p| p.is_dir())
    }
    #[cfg(not(windows))]
    {
        std::env::var_os("HOME")
            .map(|h| PathBuf::from(h).join(".mozilla").join("firefox"))
            .is_some_and(|p| p.is_dir())
    }
}

/// Tries to open YouTube directly in an installed Chromium browser's private /
/// incognito window so the user doesn't have to remember Ctrl+Shift+N.
/// Returns `true` if a private window was launched.
pub fn open_private_youtube() -> bool {
    #[cfg(windows)]
    {
        let local = std::env::var_os("LOCALAPPDATA").map(PathBuf::from);
        let pf = std::env::var_os("PROGRAMFILES").map(PathBuf::from);
        let pf86 = std::env::var_os("PROGRAMFILES(X86)").map(PathBuf::from);
        let candidates: [(&str, &str, &str); 4] = [
            (
                r"BraveSoftware\Brave-Browser\Application\brave.exe",
                "--incognito",
                "Brave",
            ),
            (
                r"Google\Chrome\Application\chrome.exe",
                "--incognito",
                "Chrome",
            ),
            (
                r"Microsoft\Edge\Application\msedge.exe",
                "--inprivate",
                "Edge",
            ),
            (r"Vivaldi\Application\vivaldi.exe", "--incognito", "Vivaldi"),
        ];
        for (rel, flag, _name) in candidates {
            for root in [&local, &pf, &pf86].into_iter().flatten() {
                let exe = root.join(rel);
                if exe.is_file() {
                    if std::process::Command::new(&exe)
                        .args([flag, YOUTUBE_URL])
                        .spawn()
                        .is_ok()
                    {
                        return true;
                    }
                }
            }
        }
        false
    }
    #[cfg(not(windows))]
    {
        for (bin, flag) in [
            ("brave-browser", "--incognito"),
            ("brave", "--incognito"),
            ("google-chrome", "--incognito"),
            ("google-chrome-stable", "--incognito"),
            ("chromium", "--incognito"),
            ("microsoft-edge", "--inprivate"),
            ("vivaldi", "--incognito"),
        ] {
            if std::process::Command::new(bin)
                .args([flag, YOUTUBE_URL])
                .spawn()
                .is_ok()
            {
                return true;
            }
        }
        false
    }
}

/// Imports a cookies export: keeps only its YouTube cookies (an export of
/// "all sites" would carry every login of the browser) and stores them for
/// yt-dlp. Returns how many cookies were kept.
pub fn import(src: &Path) -> Result<usize, String> {
    import_to(src, &stored_path())
}

fn import_to(src: &Path, dest: &Path) -> Result<usize, String> {
    let bytes = std::fs::read(src).map_err(|e| format!("{}: {e}", src.display()))?;
    let text = String::from_utf8_lossy(&bytes);
    let (kept, count) = youtube_only(&text)?;
    if let Some(dir) = dest.parent() {
        let _ = std::fs::create_dir_all(dir);
    }
    let _guard = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    replace_file(dest, &kept).map_err(|e| e.to_string())?;
    GENERATION.fetch_add(1, Ordering::SeqCst);
    tracing::info!(count, "YouTube cookies imported");
    Ok(count)
}

/// Removes the imported cookies, and every run file that holds them.
pub fn forget() {
    let _guard = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let master = stored_path();
    let _ = std::fs::remove_file(&master);
    sweep(&master, None);
    GENERATION.fetch_add(1, Ordering::SeqCst);
}

/// The YouTube cookies of a Netscape cookies file, as a file of their own.
/// Fails when there are none, or none from a signed-in session.
fn youtube_only(text: &str) -> Result<(String, usize), String> {
    let mut out = String::from("# Netscape HTTP Cookie File\n\n");
    let mut count = 0;
    let mut signed_in = false;
    for line in text.lines() {
        let line = line.trim_end_matches('\r');
        // `#HttpOnly_` lines are cookies, other `#` lines are comments.
        let body = line.strip_prefix("#HttpOnly_").unwrap_or(line);
        if body.starts_with('#') || body.trim().is_empty() {
            continue;
        }
        let fields: Vec<&str> = body.split('\t').collect();
        if fields.len() != 7 {
            continue;
        }
        let domain = fields[0].trim_start_matches('.').to_ascii_lowercase();
        if domain != "youtube.com" && !domain.ends_with(".youtube.com") {
            continue;
        }
        signed_in |= LOGIN_COOKIES.contains(&fields[5]);
        out.push_str(line);
        out.push('\n');
        count += 1;
    }
    if count == 0 {
        return Err(strings::COOKIES_NO_YOUTUBE.into());
    }
    if !signed_in {
        return Err(strings::COOKIES_SIGNED_OUT.into());
    }
    Ok((out, count))
}

#[cfg(test)]
mod tests {
    use super::*;

    const EXPORT: &str = "# Netscape HTTP Cookie File\r\n\
# https://curl.haxx.se/rfc/cookie_spec.html\r\n\
\r\n\
.youtube.com\tTRUE\t/\tTRUE\t1830000000\tSAPISID\tabc\r\n\
#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t1830000000\t__Secure-3PSID\tdef\r\n\
www.youtube.com\tFALSE\t/\tFALSE\t1830000000\tPREF\tf6=40000000\r\n\
.google.com\tTRUE\t/\tTRUE\t1830000000\tSID\tsecret\r\n\
.notyoutube.com\tTRUE\t/\tTRUE\t1830000000\tSAPISID\tx\r\n\
.bank.example\tTRUE\t/\tTRUE\t1830000000\tsession\tsecret\r\n";

    #[test]
    fn keeps_only_youtube_cookies() {
        let (out, n) = youtube_only(EXPORT).unwrap();
        assert_eq!(n, 3);
        assert!(out.starts_with("# Netscape HTTP Cookie File"));
        assert!(out.contains("#HttpOnly_.youtube.com\tTRUE"));
        assert!(!out.contains("google.com"));
        assert!(!out.contains("bank"));
        assert!(!out.contains("notyoutube"));
        assert!(!out.contains('\r'));
    }

    #[test]
    fn refuses_files_without_a_youtube_login() {
        assert_eq!(
            youtube_only("# Netscape HTTP Cookie File\n.google.com\tTRUE\t/\tTRUE\t0\tSID\tx\n"),
            Err(strings::COOKIES_NO_YOUTUBE.into())
        );
        assert_eq!(
            youtube_only(".youtube.com\tTRUE\t/\tTRUE\t0\tPREF\tx\n"),
            Err(strings::COOKIES_SIGNED_OUT.into())
        );
        assert_eq!(
            youtube_only("not a cookies file"),
            Err(strings::COOKIES_NO_YOUTUBE.into())
        );
    }

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("synctube-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn import_newest_reports_the_newest_file() {
        let dir = temp_dir("cookies-newest");
        std::fs::write(dir.join("notes.txt"), EXPORT).unwrap();
        assert_eq!(
            import_newest(&dir),
            Err(strings::COOKIES_NOT_FOUND.to_string())
        );
        std::fs::write(dir.join("www.youtube.com_cookies.txt"), "junk").unwrap();
        assert_eq!(
            import_newest(&dir),
            Err(strings::COOKIES_NO_YOUTUBE.to_string())
        );
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn run_copies_keep_rotation_but_never_undo_an_import() {
        let dir = temp_dir("cookies-runs");
        let master = dir.join("youtube-cookies.txt");
        let export = dir.join("export.txt");
        // Nothing imported: no copy, and nothing is created.
        assert!(RunCopy::of(&master).is_none());
        assert!(!master.exists());

        std::fs::write(&export, EXPORT).unwrap();
        import_to(&export, &master).unwrap();
        // A run that rotated a cookie: written back.
        let run = RunCopy::of(&master).unwrap();
        let rotated = EXPORT.replace("PREF\tf6=40000000", "PREF\trotated");
        std::fs::write(run.path(), &rotated).unwrap();
        let copy = run.path().to_path_buf();
        run.finish();
        assert!(!copy.exists());
        assert!(std::fs::read_to_string(&master)
            .unwrap()
            .contains("rotated"));

        // A run that began before a new import: its cookies are dropped.
        let stale = RunCopy::of(&master).unwrap();
        std::fs::write(&export, EXPORT.replace("abc", "fresh")).unwrap();
        import_to(&export, &master).unwrap();
        std::fs::write(stale.path(), EXPORT.replace("abc", "stale")).unwrap();
        stale.finish();
        let now = std::fs::read_to_string(&master).unwrap();
        assert!(now.contains("fresh") && !now.contains("stale"));

        // Another process imported meanwhile (same generation here): kept.
        let other = RunCopy::of(&master).unwrap();
        std::fs::write(&master, EXPORT.replace("abc", "other")).unwrap();
        std::fs::write(other.path(), EXPORT.replace("abc", "old")).unwrap();
        other.finish();
        assert!(std::fs::read_to_string(&master).unwrap().contains("other"));

        // A run whose session YouTube dropped: the import is kept.
        let out = RunCopy::of(&master).unwrap();
        std::fs::write(out.path(), ".youtube.com\tTRUE\t/\tTRUE\t0\tPREF\tx\n").unwrap();
        out.finish();
        assert!(std::fs::read_to_string(&master)
            .unwrap()
            .contains("SAPISID"));

        // Nothing but the import and the export is left with the login.
        let names: Vec<_> = std::fs::read_dir(&dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
            .collect();
        assert_eq!(names.len(), 2, "{names:?}");
        let stray = scratch_path(&master, "copy");
        std::fs::write(&stray, "x").unwrap();
        sweep(&master, None);
        assert!(!stray.exists());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
