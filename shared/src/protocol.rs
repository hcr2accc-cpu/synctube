//! Wire protocol: JSON over WebSocket, tagged with `"type"`.

use serde::{Deserialize, Serialize};
use uuid::Uuid;

/// A track in the shared queue.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Track {
    pub id: Uuid,
    pub youtube_id: String,
    pub title: String,
    pub duration_ms: Option<u64>,
    pub added_by: String,
}

/// Metadata of a track as resolved by a client (before it gets an id).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TrackInfo {
    pub youtube_id: String,
    pub title: String,
    pub duration_ms: Option<u64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
pub enum PlayStatus {
    Playing,
    Paused,
    #[default]
    Stopped,
}

/// A song the room's radio is built around, with how much it counts.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RadioSeed {
    pub youtube_id: String,
    /// Relative weight, in thousandths (1000 = a song a member chose).
    pub weight: u32,
}

/// A song a member suggests for the room's radio.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RadioCandidate {
    pub track: TrackInfo,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub channel: Option<String>,
    /// How well it fits, 0..=1000 (the member's own ranking).
    pub score: u32,
}

/// Playback timeline. The server never "ticks" a position; it stores an
/// anchor and every client derives the position from it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct PlaybackState {
    pub track_index: Option<usize>,
    pub status: PlayStatus,
    /// Server time (ms) at which the track was (or will be) at `anchor_position_ms`.
    pub anchor_server_ms: u64,
    pub anchor_position_ms: u64,
    /// Incremented on every playback change (track, play, pause, seek).
    pub version: u64,
}

impl PlaybackState {
    /// Expected track position at the given server time.
    pub fn position_at(&self, server_now_ms: u64) -> u64 {
        crate::sync::expected_position_ms(self, server_now_ms)
    }
}

/// How a member's player stands against the shared timeline (what the
/// member last reported with `ClientMsg::Status`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct MemberSync {
    /// Resolving, buffering or seeking.
    #[serde(default)]
    pub loading: bool,
    /// Drift against the timeline while playing (positive = ahead).
    #[serde(default)]
    pub drift_ms: Option<i32>,
}

/// A connected room member.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Member {
    pub id: Uuid,
    pub name: String,
    /// Missing from servers that don't relay member status. A client only
    /// sends `Status` to a server that includes it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sync: Option<MemberSync>,
}

/// Full room snapshot (small enough to send on every change).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct RoomState {
    pub name: String,
    pub queue: Vec<Track>,
    pub playback: PlaybackState,
    /// Incremented on every change of the room state (queue or playback).
    pub revision: u64,
    /// True while the server waits for clients to report `Ready` before starting.
    #[serde(default)]
    pub waiting_for_ready: bool,
    /// Radio: when the queue runs out, the room adds similar songs. Shared by
    /// everyone in the room. Missing from servers without radio (the client
    /// then hides the switch).
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub radio: Option<bool>,
}

impl RoomState {
    /// The track the playback state points to, if any.
    pub fn current_track(&self) -> Option<&Track> {
        self.playback.track_index.and_then(|i| self.queue.get(i))
    }
}

/// Messages sent by clients.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum ClientMsg {
    Join {
        room: String,
        #[serde(default)]
        password: Option<String>,
        name: String,
        /// The client can answer `RadioRequest`.
        #[serde(default, skip_serializing_if = "std::ops::Not::not")]
        radio: bool,
    },
    /// Ask to add a YouTube URL. The server validates it and answers the same
    /// client with `ResolveRequest`; the client resolves metadata locally.
    Add {
        url: String,
    },
    AddResolved {
        request_id: u64,
        tracks: Vec<TrackInfo>,
    },
    /// Fills in the duration of queued tracks that were added without one
    /// (quick adds use a fast title lookup and learn the duration later).
    Duration {
        youtube_id: String,
        duration_ms: u64,
    },
    Play,
    Pause,
    Seek {
        position_ms: u64,
    },
    /// `version` is the playback version the command was based on; stale
    /// commands are ignored so a simultaneous double-skip skips once.
    Next {
        #[serde(default)]
        version: Option<u64>,
    },
    Previous {
        #[serde(default)]
        version: Option<u64>,
    },
    /// Jump directly to a track in the queue.
    PlayTrack {
        track_id: Uuid,
    },
    Remove {
        track_id: Uuid,
    },
    Move {
        track_id: Uuid,
        new_index: usize,
    },
    /// The client has the current track loaded and positioned for `version`.
    Ready {
        version: u64,
    },
    /// The client reached the end of the track (or cannot play it).
    Ended {
        version: u64,
    },
    Ping {
        client_ms: u64,
    },
    /// How this client's player is doing; relayed to the room in `Members`.
    Status {
        #[serde(default)]
        loading: bool,
        #[serde(default)]
        drift_ms: Option<i32>,
    },
    /// Turns the room's radio on or off (for everyone).
    SetRadio {
        on: bool,
    },
    /// Answer to a `RadioRequest` that carried a `vibe`: the member's
    /// suggestions, best first (empty when none).
    RadioCandidates {
        request_id: u64,
        songs: Vec<RadioCandidate>,
    },
    Leave,
}

/// Messages sent by the server.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum ServerMsg {
    Welcome {
        you: Member,
        room_state: RoomState,
        server_ms: u64,
    },
    State {
        room_state: RoomState,
    },
    ResolveRequest {
        request_id: u64,
        url: String,
    },
    Pong {
        client_ms: u64,
        server_ms: u64,
    },
    Members {
        list: Vec<Member>,
    },
    Error {
        message: String,
    },
    /// Join was refused (e.g. wrong password); the connection will close and
    /// the client should not auto-reconnect.
    Rejected {
        message: String,
    },
    Toast {
        message: String,
    },
    /// Radio: find songs similar to `seeds` (YouTube ids, newest last) and
    /// answer with `AddResolved { request_id, .. }`. Sent only to clients
    /// that joined with `radio: true`.
    ///
    /// Newer servers also send the room's `vibe` (the seeds this member
    /// should look at, weighted) and songs to `avoid`; a client that
    /// understands them blends in its own taste and answers with
    /// `RadioCandidates` instead.
    RadioRequest {
        request_id: u64,
        seeds: Vec<String>,
        #[serde(default, skip_serializing_if = "Vec::is_empty")]
        vibe: Vec<RadioSeed>,
        #[serde(default, skip_serializing_if = "Vec::is_empty")]
        avoid: Vec<String>,
    },
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn client_msg_json_shape() {
        let m = ClientMsg::Seek { position_ms: 1500 };
        let s = serde_json::to_string(&m).unwrap();
        assert_eq!(s, r#"{"type":"Seek","position_ms":1500}"#);
        let back: ClientMsg = serde_json::from_str(&s).unwrap();
        assert_eq!(back, m);
    }

    #[test]
    fn next_without_version_parses() {
        let m: ClientMsg = serde_json::from_str(r#"{"type":"Next"}"#).unwrap();
        assert_eq!(m, ClientMsg::Next { version: None });
        let m: ClientMsg = serde_json::from_str(r#"{"type":"Play"}"#).unwrap();
        assert_eq!(m, ClientMsg::Play);
    }

    #[test]
    fn member_without_sync_parses() {
        let id = Uuid::new_v4();
        let m: Member = serde_json::from_str(&format!(r#"{{"id":"{id}","name":"Ana"}}"#)).unwrap();
        assert_eq!(m.sync, None);
        // And a member without status serializes the old way.
        assert!(!serde_json::to_string(&m).unwrap().contains("sync"));
    }

    #[test]
    fn radio_fields_are_optional() {
        let m: ClientMsg =
            serde_json::from_str(r#"{"type":"Join","room":"a","name":"b"}"#).unwrap();
        assert!(matches!(m, ClientMsg::Join { radio: false, .. }));
        let old = ClientMsg::Join {
            room: "a".into(),
            password: None,
            name: "b".into(),
            radio: false,
        };
        assert!(!serde_json::to_string(&old).unwrap().contains("radio"));
        let st: RoomState = serde_json::from_str(
            r#"{"name":"a","queue":[],"playback":{"track_index":null,"status":"Stopped","anchor_server_ms":0,"anchor_position_ms":0,"version":0},"revision":0}"#,
        )
        .unwrap();
        assert_eq!(st.radio, None);
    }

    #[test]
    fn radio_request_without_vibe_parses() {
        let m: ServerMsg =
            serde_json::from_str(r#"{"type":"RadioRequest","request_id":3,"seeds":["a"]}"#)
                .unwrap();
        assert_eq!(
            m,
            ServerMsg::RadioRequest {
                request_id: 3,
                seeds: vec!["a".into()],
                vibe: vec![],
                avoid: vec![],
            }
        );
        let s = serde_json::to_string(&m).unwrap();
        assert!(!s.contains("vibe") && !s.contains("avoid"));
        let c: ClientMsg = serde_json::from_str(
            r#"{"type":"RadioCandidates","request_id":3,"songs":[{"track":{"youtube_id":"x","title":"t","duration_ms":null},"score":5}]}"#,
        )
        .unwrap();
        assert!(
            matches!(c, ClientMsg::RadioCandidates { ref songs, .. } if songs[0].channel.is_none())
        );
    }

    #[test]
    fn server_msg_roundtrip() {
        let st = RoomState {
            name: "ekipa".into(),
            queue: vec![Track {
                id: Uuid::new_v4(),
                youtube_id: "dQw4w9WgXcQ".into(),
                title: "Pesma".into(),
                duration_ms: Some(1000),
                added_by: "Ana".into(),
            }],
            playback: PlaybackState {
                track_index: Some(0),
                status: PlayStatus::Playing,
                anchor_server_ms: 10,
                anchor_position_ms: 20,
                version: 3,
            },
            revision: 7,
            waiting_for_ready: false,
            radio: Some(true),
        };
        let m = ServerMsg::State { room_state: st };
        let s = serde_json::to_string(&m).unwrap();
        assert!(s.starts_with(r#"{"type":"State""#));
        let back: ServerMsg = serde_json::from_str(&s).unwrap();
        assert_eq!(back, m);
    }
}
