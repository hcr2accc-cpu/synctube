//! JavaScript runtime for yt-dlp.
//!
//! With a YouTube login, yt-dlp talks to YouTube as a signed-in web player,
//! and its stream URLs only work after solving YouTube's JavaScript
//! challenges (signature and "n"). Without a runtime YouTube then offers
//! nothing but thumbnails ("Requested format is not available"). Deno is
//! yt-dlp's default runtime; Node.js also works. One already installed is
//! used, otherwise Deno is downloaded into `<app dir>/bin/` the first time
//! a login is set.

use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};

use crate::paths::find_tool;

#[cfg(windows)]
const DENO_EXE: &str = "deno.exe";
#[cfg(not(windows))]
const DENO_EXE: &str = "deno";
#[cfg(windows)]
const NODE_EXE: &str = "node.exe";
#[cfg(not(windows))]
const NODE_EXE: &str = "node";

#[cfg(windows)]
const DENO_URL: &str =
    "https://github.com/denoland/deno/releases/latest/download/deno-x86_64-pc-windows-msvc.zip";
#[cfg(all(not(windows), target_arch = "aarch64"))]
const DENO_URL: &str =
    "https://github.com/denoland/deno/releases/latest/download/deno-aarch64-unknown-linux-gnu.zip";
#[cfg(all(not(windows), not(target_arch = "aarch64")))]
const DENO_URL: &str =
    "https://github.com/denoland/deno/releases/latest/download/deno-x86_64-unknown-linux-gnu.zip";

/// A JavaScript runtime yt-dlp can use.
#[derive(Debug, Clone, PartialEq)]
pub struct JsRuntime {
    /// yt-dlp's name for it (`deno`, `node`).
    pub kind: &'static str,
    pub path: PathBuf,
}

impl JsRuntime {
    /// The `--js-runtimes` value.
    pub fn arg(&self) -> String {
        format!("{}:{}", self.kind, self.path.display())
    }
}

/// An installed runtime: Deno (next to the app, in its bin dir or on
/// `PATH`), else Node.js on `PATH`.
pub fn find() -> Option<JsRuntime> {
    find_tool(DENO_EXE)
        .map(|path| JsRuntime { kind: "deno", path })
        .or_else(|| find_tool(NODE_EXE).map(|path| JsRuntime { kind: "node", path }))
}

/// Downloads Deno into the app's bin dir. Blocking (tens of MB).
pub fn install_deno() -> Result<JsRuntime, String> {
    let bin = crate::paths::bin_dir();
    fs::create_dir_all(&bin).map_err(|e| format!("{}: {e}", bin.display()))?;
    let archive = bin.join("deno-download.zip");
    let downloaded = crate::deps::download(&crate::deps::agent(), DENO_URL, &archive, |_, _| {});
    let dest = bin.join(DENO_EXE);
    let extracted = downloaded.and_then(|()| extract(&archive, DENO_EXE, &dest));
    let _ = fs::remove_file(&archive);
    extracted?;
    make_executable(&dest)?;
    crate::deps::verify(&dest)?;
    tracing::info!(path = %dest.display(), "Deno installed");
    Ok(JsRuntime {
        kind: "deno",
        path: dest,
    })
}

/// Extracts the file called `name` (in any folder) from a zip archive.
fn extract(archive: &Path, name: &str, dest: &Path) -> Result<(), String> {
    let file = fs::File::open(archive).map_err(|e| format!("{}: {e}", archive.display()))?;
    let mut zip = zip::ZipArchive::new(file).map_err(|e| format!("zip: {e}"))?;
    for i in 0..zip.len() {
        let mut entry = zip.by_index(i).map_err(|e| format!("zip: {e}"))?;
        let full = entry.name().map(|n| n.into_owned()).unwrap_or_default();
        let base = full.rsplit(['/', '\\']).next().unwrap_or("");
        if entry.is_dir() || !base.eq_ignore_ascii_case(name) {
            continue;
        }
        let mut data = Vec::with_capacity(entry.size() as usize);
        entry
            .read_to_end(&mut data)
            .map_err(|e| format!("zip: {e}"))?;
        if data.is_empty() {
            return Err(format!("zip: {name} is empty"));
        }
        let part = dest.with_extension("part");
        fs::write(&part, &data).map_err(|e| format!("{}: {e}", part.display()))?;
        let _ = fs::remove_file(dest);
        return fs::rename(&part, dest).map_err(|e| format!("{}: {e}", dest.display()));
    }
    Err(format!("zip: {name} not in archive"))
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn runtime_arg_names_kind_and_path() {
        let rt = JsRuntime {
            kind: "deno",
            path: PathBuf::from("C:/x/deno.exe"),
        };
        assert_eq!(rt.arg(), "deno:C:/x/deno.exe");
    }

    #[test]
    fn extracts_the_named_file_from_a_folder() {
        use std::io::Write;
        let dir = std::env::temp_dir().join(format!("synctube-zip-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let archive = dir.join("a.zip");
        let mut w = zip::ZipWriter::new(fs::File::create(&archive).unwrap());
        let opts = zip::write::SimpleFileOptions::default();
        w.start_file("readme.txt", opts).unwrap();
        w.write_all(b"hi").unwrap();
        w.start_file("bin/deno.exe", opts).unwrap();
        w.write_all(b"binary").unwrap();
        w.finish().unwrap();
        let dest = dir.join("deno.exe");
        extract(&archive, "deno.exe", &dest).unwrap();
        assert_eq!(fs::read(&dest).unwrap(), b"binary");
        assert!(extract(&archive, "node.exe", &dir.join("n")).is_err());
        let _ = fs::remove_dir_all(&dir);
    }
}
