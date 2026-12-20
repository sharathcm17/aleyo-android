//! Aleyo's download engines for Android: files over several connections
//! (`turbo`) and torrents (`torrent`). Both are the desktop app's own code.
//!
//! The app talks to them in JSON: `Core::send` takes a command, and
//! `Core::next` waits for news.
#![cfg_attr(not(target_os = "android"), allow(dead_code))]
mod torrent;
mod turbo;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    path::{Path, PathBuf},
    sync::{
        mpsc::{channel, Receiver},
        Mutex,
    },
};
use torrent::{Contents, Torrents};
use turbo::{Source, Turbo, Unfinished};

#[derive(Serialize, Clone, Copy, PartialEq, Debug)]
#[serde(rename_all = "snake_case")]
pub enum State {
    Active,
    Paused,
    Done,
    Failed,
    /// A torrent looking at what it already has.
    Checking,
    /// A finished torrent still uploading to others.
    Sharing,
}

/// `name`, or "name (2)" and so on if that is taken.
pub fn free_path(dir: &Path, name: &str, taken: impl Fn(&Path) -> bool) -> PathBuf {
    let file = Path::new(name);
    let stem = file.file_stem().and_then(|s| s.to_str()).unwrap_or("download");
    let ext = file.extension().and_then(|s| s.to_str()).map(|e| format!(".{e}")).unwrap_or_default();
    let mut path = dir.join(format!("{stem}{ext}"));
    let mut n = 2;
    while taken(&path) {
        path = dir.join(format!("{stem} ({n}){ext}"));
        n += 1;
    }
    path
}

#[derive(Deserialize)]
#[serde(tag = "cmd", rename_all = "snake_case")]
enum Command {
    Start { id: u64, source: Source, connections: u32, private: bool },
    Restore { id: u64, left: Unfinished },
    Resume { id: u64, connections: u32 },
    Pause { id: u64 },
    Cancel { id: u64 },
    /// Everything to offer again after a restart.
    Unfinished,
    MagnetName { link: String },
    LookUp { link: String },
    StopLooking,
    OpenTorrent { path: PathBuf },
    /// Starts the torrent found by `LookUp` or `OpenTorrent`.
    StartTorrent { id: u64, files: Vec<usize>, dir: PathBuf, private: bool },
    RestoreTorrent { id: u64, saved: torrent::Saved },
    ResumeTorrent { id: u64 },
    PauseTorrent { id: u64 },
    CancelTorrent { id: u64 },
    StopSharing { id: u64 },
    Share { on: bool },
}

struct Core {
    turbo: Turbo,
    torrents: Torrents,
    /// What the last look-up or torrent file holds.
    found: Mutex<Option<Contents>>,
    news: Mutex<Receiver<News>>,
}

enum News {
    File(turbo::News),
    Torrent(torrent::News),
}

impl Core {
    fn new(dir: PathBuf, share: bool) -> std::io::Result<Self> {
        let (tx, news) = channel();
        let other = tx.clone();
        let turbo = Turbo::new(move |n| drop(tx.send(News::File(n))))?;
        let torrents = Torrents::new(dir.join("torrents"), share, move |n| drop(other.send(News::Torrent(n))))?;
        Ok(Self { turbo, torrents, found: Mutex::default(), news: Mutex::new(news) })
    }

    /// The answer is `{}`, the answer asked for, or `{"error": ...}`.
    fn send(&self, command: &str) -> Value {
        match serde_json::from_str(command).map_err(|e| e.to_string()).and_then(|c| self.run(c)) {
            Ok(answer) => answer,
            Err(error) => json!({ "error": error }),
        }
    }

    fn run(&self, command: Command) -> Result<Value, String> {
        match command {
            Command::Start { id, source, connections, private } => self.turbo.start(id, source, connections, private),
            Command::Restore { id, left } => self.turbo.restore(id, left),
            Command::Resume { id, connections } => self.turbo.resume(id, None, connections),
            Command::Pause { id } => self.turbo.pause(id),
            Command::Cancel { id } => self.turbo.cancel(id),
            Command::Unfinished => return Ok(json!({ "files": self.turbo.unfinished(), "torrents": self.torrents.unfinished() })),
            Command::MagnetName { link } => return torrent::magnet_name(&link).map(|name| json!({ "name": name })),
            Command::LookUp { link } => self.torrents.look_up(&link),
            Command::StopLooking => self.torrents.stop_looking(),
            Command::OpenTorrent { path } => {
                let contents = torrent::open_file(&path)?;
                let answer = json!(contents);
                *self.found.lock().unwrap() = Some(contents);
                return Ok(answer);
            }
            Command::StartTorrent { id, files, dir, private } => {
                let mut found = self.found.lock().unwrap();
                let contents = found.as_ref().ok_or("That torrent is no longer open.")?;
                if self.torrents.has(contents) {
                    return Err("This torrent is already in your list.".into());
                }
                self.torrents.start(id, found.take().unwrap(), files, &dir, private);
            }
            Command::RestoreTorrent { id, saved } => {
                if !self.torrents.restore(id, saved) {
                    return Err("gone".into());
                }
            }
            Command::ResumeTorrent { id } => self.torrents.resume(id),
            Command::PauseTorrent { id } => self.torrents.pause(id),
            Command::CancelTorrent { id } => self.torrents.cancel(id),
            Command::StopSharing { id } => self.torrents.stop_sharing(id),
            Command::Share { on } => self.torrents.set_share(on),
        }
        Ok(json!({}))
    }

    /// Waits for the next thing worth telling.
    fn next(&self) -> Value {
        let Ok(news) = self.news.lock().unwrap().recv() else { return json!({}) };
        match news {
            News::File(turbo::News::Ready(id)) => json!({ "kind": "ready", "id": id }),
            News::File(turbo::News::Declined(id)) => json!({ "kind": "declined", "id": id }),
            News::File(turbo::News::Progress { id, path, received, total, state, parts, error }) => {
                json!({ "kind": "progress", "id": id, "path": path, "received": received, "total": total, "state": state, "parts": parts, "error": error })
            }
            News::Torrent(torrent::News::Progress { id, path, received, total, state, up, peers, error }) => {
                json!({ "kind": "progress", "id": id, "path": path, "received": received, "total": total, "state": state, "up": up, "peers": peers, "error": error })
            }
            News::Torrent(torrent::News::Found(contents)) => {
                let news = json!({ "kind": "found", "contents": contents });
                *self.found.lock().unwrap() = Some(contents);
                news
            }
            News::Torrent(torrent::News::NotFound(error)) => json!({ "kind": "not_found", "error": error }),
        }
    }
}

#[cfg(target_os = "android")]
mod bridge {
    use super::*;
    use jni::{
        errors::{Error, ThrowRuntimeExAndDefault},
        objects::{JClass, JObject, JString},
        sys::jboolean,
        EnvUnowned,
    };
    use std::sync::OnceLock;

    static CORE: OnceLock<Core> = OnceLock::new();

    /// Returns an error message, or an empty text.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_app_aleyo_Core_open<'a>(mut env: EnvUnowned<'a>, _: JClass<'a>, context: JObject<'a>, dir: JString<'a>, share: jboolean) -> JString<'a> {
        env.with_env(|env| -> Result<_, Error> {
            rustls_platform_verifier::android::init_with_env(env, context)?;
            let problem = match Core::new(dir.to_string().into(), share) {
                Ok(core) => {
                    let _ = CORE.set(core);
                    String::new()
                }
                Err(e) => e.to_string(),
            };
            env.new_string(problem)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_app_aleyo_Core_send<'a>(mut env: EnvUnowned<'a>, _: JClass<'a>, command: JString<'a>) -> JString<'a> {
        env.with_env(|env| -> Result<_, Error> {
            let answer = CORE.get().map_or(json!({ "error": "not open" }), |c| c.send(&command.to_string()));
            env.new_string(answer.to_string())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_app_aleyo_Core_next<'a>(mut env: EnvUnowned<'a>, _: JClass<'a>) -> JString<'a> {
        env.with_env(|env| -> Result<_, Error> {
            let news = CORE.get().map_or(json!({}), Core::next);
            env.new_string(news.to_string())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn commands_are_understood() {
        let dir = std::env::temp_dir().join("aleyo-core-test");
        let core = Core::new(dir, false).unwrap();
        assert_eq!(core.send(r#"{"cmd":"unfinished"}"#), json!({ "files": [], "torrents": [] }));
        assert_eq!(core.send(r#"{"cmd":"share","on":true}"#), json!({}));
        assert!(core.send(r#"{"cmd":"start_torrent","id":1,"files":[0],"dir":"/x","private":false}"#)["error"].is_string());
        assert!(core.send(r#"{"cmd":"magnet_name","link":"magnet:?dn=x"}"#)["error"].is_string());
        assert!(core.send("nonsense")["error"].is_string());
        let left = r#"{"cmd":"restore","id":3,"left":{"source":{"url":"https://a.com/f","path":"/x/f","size":9,"referer":null,"agent":"x"},"received":4}}"#;
        assert_eq!(core.send(left), json!({}));
        assert_eq!(core.send(r#"{"cmd":"unfinished"}"#)["files"][0]["received"], 4);
    }

    #[test]
    fn names_never_overwrite() {
        let taken = ["/d/a.zip", "/d/a (2).zip"];
        assert_eq!(free_path(Path::new("/d"), "a.zip", |p| taken.contains(&p.to_str().unwrap())), Path::new("/d/a (3).zip"));
    }
}
