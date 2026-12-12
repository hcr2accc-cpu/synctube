//! One tokio task per room. All state mutations happen here, so there are no
//! lock races between connections.

use std::collections::{HashMap, HashSet, VecDeque};
use std::sync::Arc;
use std::time::{Duration, Instant};

use shared::limits::{clamp_chars, MAX_QUEUE, MAX_TITLE_CHARS};
use shared::youtube::{is_valid_video_id, parse_youtube_url, playlist_url, watch_url, YoutubeRef};
use shared::{
    ClientMsg, Member, MemberSync, PlayStatus, PlaybackState, RadioCandidate, RoomState, ServerMsg,
    Track,
};
use tokio::sync::{mpsc, oneshot};
use uuid::Uuid;

use crate::conn::Out;
use crate::radio::{self, Played};
use crate::{now_ms, strings, AppState};

/// Longest track duration accepted from clients (24 h).
const MAX_DURATION_MS: u64 = 24 * 60 * 60 * 1000;
/// Pending resolve requests expire after this long.
const RESOLVE_TTL: Duration = Duration::from_secs(180);
/// Radio adds at most this many songs at a time.
const RADIO_BATCH: usize = 5;
/// How many songs that left the player the room remembers for the radio.
const MAX_PLAYED: usize = 200;
/// Max outstanding resolve requests per connection.
const MAX_PENDING_PER_CONN: usize = 5;
/// "Previous" restarts the current track when it played longer than this.
const PREVIOUS_RESTART_MS: u64 = 3000;
/// Reported drift is only for display; keep it in a sane range.
const MAX_REPORTED_DRIFT_MS: i32 = 10_000;

pub(crate) enum RoomCmd {
    Join {
        conn: Uuid,
        name: String,
        password: Option<String>,
        radio: bool,
        out: mpsc::Sender<Out>,
        reply: oneshot::Sender<Result<(), String>>,
    },
    Msg {
        conn: Uuid,
        msg: ClientMsg,
    },
    Leave {
        conn: Uuid,
    },
}

struct MemberConn {
    id: Uuid,
    name: String,
    out: mpsc::Sender<Out>,
    /// Last status the member reported.
    sync: MemberSync,
    /// The client can answer `RadioRequest`.
    radio: bool,
}

/// A `RadioRequest` sent to every radio member at once.
struct RadioRound {
    request_id: u64,
    /// Members that have not answered yet.
    waiting: HashSet<Uuid>,
    /// Suggestions per member, in the order they answered.
    answers: Vec<Vec<RadioCandidate>>,
    deadline: Instant,
}

struct Barrier {
    version: u64,
    deadline: Instant,
    ready: HashSet<Uuid>,
    /// Members present when loading began. Someone who joins later does not
    /// hold the others back; they catch up on their own once playback runs.
    waiting_for: HashSet<Uuid>,
}

struct Room {
    name: String,
    app: AppState,
    password: Option<String>,
    created: bool,
    members: Vec<MemberConn>,
    queue: Vec<Track>,
    playback: PlaybackState,
    revision: u64,
    barrier: Option<Barrier>,
    pending: HashMap<u64, (Uuid, Instant)>,
    next_request_id: u64,
    empty_since: Option<Instant>,
    dirty: bool,
    radio: bool,
    radio_round: Option<RadioRound>,
    /// Songs that left the player, oldest first (the room's vibe).
    played: VecDeque<Played>,
    /// Channels of the songs the radio added, so the next batch differs.
    radio_channels: HashMap<String, String>,
    /// Members already asked to refill after the queue track `radio_for`.
    radio_tried: HashSet<Uuid>,
    radio_for: Option<Uuid>,
    radio_turn: usize,
}

pub(crate) async fn run_room(
    name: String,
    generation: u64,
    mut rx: mpsc::Receiver<RoomCmd>,
    app: AppState,
) {
    let mut room = Room {
        name: name.clone(),
        app: app.clone(),
        password: None,
        created: false,
        members: Vec::new(),
        queue: Vec::new(),
        playback: PlaybackState::default(),
        revision: 0,
        barrier: None,
        pending: HashMap::new(),
        next_request_id: 1,
        empty_since: Some(Instant::now()),
        dirty: false,
        radio: false,
        radio_round: None,
        played: VecDeque::new(),
        radio_channels: HashMap::new(),
        radio_tried: HashSet::new(),
        radio_for: None,
        radio_turn: 0,
    };
    loop {
        let deadline = room.next_deadline();
        tokio::select! {
            cmd = rx.recv() => match cmd {
                Some(cmd) => room.handle(cmd),
                None => break,
            },
            _ = sleep_until_opt(deadline) => room.on_timer(),
        }
        room.maybe_fill_radio();
        room.flush();
        if room.expired() {
            app.remove_room(&name, generation);
            break;
        }
    }
}

async fn sleep_until_opt(deadline: Option<Instant>) {
    match deadline {
        Some(d) => tokio::time::sleep_until(d.into()).await,
        None => std::future::pending().await,
    }
}

impl Room {
    fn cfg(&self) -> &crate::Config {
        self.app.config()
    }

    fn snapshot(&self) -> RoomState {
        RoomState {
            name: self.name.clone(),
            queue: self.queue.clone(),
            playback: self.playback.clone(),
            revision: self.revision,
            waiting_for_ready: self.barrier.is_some(),
            radio: Some(self.radio),
        }
    }

    fn members_list(&self) -> Vec<Member> {
        self.members
            .iter()
            .map(|m| Member {
                id: m.id,
                name: m.name.clone(),
                sync: Some(m.sync),
            })
            .collect()
    }

    fn send_to(&self, conn: Uuid, msg: &ServerMsg) {
        if let Some(m) = self.members.iter().find(|m| m.id == conn) {
            send(&m.out, msg);
        }
    }

    fn broadcast(&self, msg: &ServerMsg) {
        let text: Arc<str> = match serde_json::to_string(msg) {
            Ok(s) => s.into(),
            Err(_) => return,
        };
        for m in &self.members {
            if m.out.try_send(Out::Text(text.clone())).is_err() {
                tracing::warn!(member = %m.name, "outgoing queue full, dropping message");
            }
        }
    }

    fn broadcast_except(&self, conn: Uuid, msg: &ServerMsg) {
        for m in self.members.iter().filter(|m| m.id != conn) {
            send(&m.out, msg);
        }
    }

    fn toast_all(&self, message: String) {
        self.broadcast(&ServerMsg::Toast { message });
    }

    fn error(&self, conn: Uuid, message: &str) {
        self.send_to(
            conn,
            &ServerMsg::Error {
                message: message.to_string(),
            },
        );
    }

    /// Marks the state as changed; it is broadcast once after the command.
    fn touch(&mut self) {
        self.revision += 1;
        self.dirty = true;
    }

    fn flush(&mut self) {
        if self.dirty {
            self.dirty = false;
            let msg = ServerMsg::State {
                room_state: self.snapshot(),
            };
            self.broadcast(&msg);
        }
    }

    fn expired(&self) -> bool {
        self.members.is_empty()
            && self
                .empty_since
                .is_some_and(|t| t.elapsed() >= self.cfg().empty_room_ttl)
    }

    fn current_duration(&self) -> Option<u64> {
        self.playback
            .track_index
            .and_then(|i| self.queue.get(i))
            .and_then(|t| t.duration_ms)
    }

    fn current_position(&self, now: u64) -> u64 {
        shared::sync::expected_position_clamped(&self.playback, now, self.current_duration())
    }

    fn next_deadline(&self) -> Option<Instant> {
        let mut deadline: Option<Instant> = None;
        let mut consider = |d: Instant| {
            deadline = Some(deadline.map_or(d, |cur| cur.min(d)));
        };
        if let Some(b) = &self.barrier {
            consider(b.deadline);
        }
        if let Some(r) = &self.radio_round {
            consider(r.deadline);
        }
        if let Some(end_ms) = self.auto_advance_at_ms() {
            let now = now_ms();
            consider(Instant::now() + Duration::from_millis(end_ms.saturating_sub(now)));
        }
        if self.members.is_empty() {
            if let Some(t) = self.empty_since {
                consider(t + self.cfg().empty_room_ttl);
            }
        }
        deadline
    }

    /// Server time at which the current track should be over (plus grace).
    fn auto_advance_at_ms(&self) -> Option<u64> {
        if self.playback.status != PlayStatus::Playing {
            return None;
        }
        let dur = self.current_duration()?;
        Some(
            self.playback.anchor_server_ms
                + dur.saturating_sub(self.playback.anchor_position_ms)
                + self.cfg().end_grace_ms,
        )
    }

    fn on_timer(&mut self) {
        let now = Instant::now();
        if self.barrier.as_ref().is_some_and(|b| now >= b.deadline) {
            tracing::debug!(room = %self.name, "ready barrier timed out");
            self.go_playing(self.start_lead_ms());
        }
        if self.radio_round.as_ref().is_some_and(|r| now >= r.deadline) {
            tracing::debug!(room = %self.name, "radio round timed out");
            self.finish_radio();
        }
        if self.auto_advance_at_ms().is_some_and(|t| now_ms() >= t) {
            tracing::debug!(room = %self.name, "auto-advance on server timeline");
            self.advance();
        }
    }

    /// Lead time before starting playback: 0 ms when alone in the room so
    /// solo playback starts immediately with no sync wait.
    fn start_lead_ms(&self) -> u64 {
        if self.members.len() <= 1 {
            0
        } else {
            self.cfg().start_lead_ms
        }
    }

    fn resume_lead_ms(&self) -> u64 {
        if self.members.len() <= 1 {
            0
        } else {
            self.cfg().resume_lead_ms
        }
    }

    // ----- playback transitions -------------------------------------------------

    /// Loads track `idx` paused at `position_ms` and waits for `Ready`.
    fn begin_loading(&mut self, idx: usize, position_ms: u64, timeout: Duration) {
        if self.queue.get(idx).map(|t| t.id) != self.current_track().map(|t| t.id) {
            self.note_current_end();
        }
        let version = self.playback.version + 1;
        self.playback = PlaybackState {
            track_index: Some(idx),
            status: PlayStatus::Paused,
            anchor_server_ms: now_ms(),
            anchor_position_ms: position_ms,
            version,
        };
        self.barrier = Some(Barrier {
            version,
            deadline: Instant::now() + timeout,
            ready: HashSet::new(),
            waiting_for: self.members.iter().map(|m| m.id).collect(),
        });
        self.touch();
    }

    fn start_track(&mut self, idx: usize) {
        let timeout = self.cfg().barrier_timeout;
        self.begin_loading(idx, 0, timeout);
    }

    fn go_playing(&mut self, lead_ms: u64) {
        if self.playback.track_index.is_none() {
            return;
        }
        self.barrier = None;
        self.playback.status = PlayStatus::Playing;
        self.playback.anchor_server_ms = now_ms() + lead_ms;
        self.playback.version += 1;
        self.touch();
    }

    fn pause(&mut self) {
        let now = now_ms();
        match self.playback.status {
            PlayStatus::Playing => {
                self.playback.anchor_position_ms = self.current_position(now);
            }
            PlayStatus::Paused if self.barrier.is_some() => {}
            _ => return,
        }
        self.barrier = None;
        self.playback.status = PlayStatus::Paused;
        self.playback.anchor_server_ms = now;
        self.playback.version += 1;
        self.touch();
    }

    fn stop(&mut self) {
        self.note_current_end();
        self.barrier = None;
        self.playback = PlaybackState {
            track_index: None,
            status: PlayStatus::Stopped,
            anchor_server_ms: now_ms(),
            anchor_position_ms: 0,
            version: self.playback.version + 1,
        };
        self.touch();
    }

    fn advance(&mut self) {
        match self.playback.track_index {
            Some(i) if i + 1 < self.queue.len() => self.start_track(i + 1),
            _ => self.stop(),
        }
    }

    fn check_barrier(&mut self) {
        let done = match &self.barrier {
            Some(b) => {
                !self.members.is_empty()
                    && self
                        .members
                        .iter()
                        .filter(|m| b.waiting_for.contains(&m.id))
                        .all(|m| b.ready.contains(&m.id))
            }
            None => false,
        };
        if done {
            self.go_playing(self.start_lead_ms());
        }
    }

    fn is_stale(&self, version: Option<u64>) -> bool {
        version.is_some_and(|v| v != self.playback.version)
    }

    // ----- commands -------------------------------------------------------------

    fn handle(&mut self, cmd: RoomCmd) {
        match cmd {
            RoomCmd::Join {
                conn,
                name,
                password,
                radio,
                out,
                reply,
            } => self.join(conn, name, password, radio, out, reply),
            RoomCmd::Leave { conn } => self.leave(conn),
            RoomCmd::Msg { conn, msg } => {
                if self.members.iter().any(|m| m.id == conn) {
                    self.handle_msg(conn, msg);
                }
            }
        }
    }

    fn join(
        &mut self,
        conn: Uuid,
        name: String,
        password: Option<String>,
        radio: bool,
        out: mpsc::Sender<Out>,
        reply: oneshot::Sender<Result<(), String>>,
    ) {
        let password = password.filter(|p| !p.is_empty());
        if !self.created {
            self.created = true;
            self.password = password.clone();
        }
        if self.password.is_some() && self.password != password {
            let _ = reply.send(Err(strings::WRONG_PASSWORD.to_string()));
            return;
        }
        if self.members.len() >= self.cfg().max_members {
            let _ = reply.send(Err(strings::ROOM_FULL.to_string()));
            return;
        }
        if reply.send(Ok(())).is_err() {
            return;
        }
        let me = Member {
            id: conn,
            name: name.clone(),
            sync: Some(MemberSync::default()),
        };
        self.members.push(MemberConn {
            id: conn,
            name: name.clone(),
            out,
            sync: MemberSync::default(),
            radio,
        });
        self.empty_since = None;
        tracing::info!(room = %self.name, %name, members = self.members.len(), "member joined");
        self.send_to(
            conn,
            &ServerMsg::Welcome {
                you: me,
                room_state: self.snapshot(),
                server_ms: now_ms(),
            },
        );
        self.broadcast(&ServerMsg::Members {
            list: self.members_list(),
        });
        self.broadcast_except(
            conn,
            &ServerMsg::Toast {
                message: strings::joined(&name),
            },
        );
    }

    fn leave(&mut self, conn: Uuid) {
        let Some(pos) = self.members.iter().position(|m| m.id == conn) else {
            return;
        };
        let m = self.members.remove(pos);
        self.pending.retain(|_, (c, _)| *c != conn);
        if let Some(r) = &mut self.radio_round {
            r.waiting.remove(&conn);
            if r.waiting.is_empty() {
                self.finish_radio();
            }
        }
        tracing::info!(room = %self.name, name = %m.name, members = self.members.len(), "member left");
        if self.members.is_empty() {
            self.empty_since = Some(Instant::now());
            // Nobody listens: hold the position instead of running the queue.
            self.pause();
            return;
        }
        if let Some(b) = &mut self.barrier {
            b.ready.remove(&conn);
            b.waiting_for.remove(&conn);
        }
        self.broadcast(&ServerMsg::Members {
            list: self.members_list(),
        });
        self.toast_all(strings::left(&m.name));
        self.check_barrier();
    }

    fn member_name(&self, conn: Uuid) -> String {
        self.members
            .iter()
            .find(|m| m.id == conn)
            .map(|m| m.name.clone())
            .unwrap_or_default()
    }

    fn handle_msg(&mut self, conn: Uuid, msg: ClientMsg) {
        let now = now_ms();
        match msg {
            ClientMsg::Join { .. } => self.error(conn, strings::ALREADY_JOINED),
            ClientMsg::Ping { .. } | ClientMsg::Leave => {}
            ClientMsg::SetRadio { on } => {
                if self.radio != on {
                    self.radio = on;
                    self.radio_tried.clear();
                    self.touch();
                    let name = self.member_name(conn);
                    self.broadcast_except(
                        conn,
                        &ServerMsg::Toast {
                            message: strings::radio_switched(&name, on),
                        },
                    );
                }
            }
            ClientMsg::Add { url } => self.add(conn, &url),
            ClientMsg::AddResolved { request_id, tracks } => {
                self.add_resolved(conn, request_id, tracks)
            }
            ClientMsg::RadioCandidates { request_id, songs } => {
                self.radio_answer(conn, request_id, songs)
            }
            ClientMsg::Duration {
                youtube_id,
                duration_ms,
            } => self.set_duration(&youtube_id, duration_ms),
            ClientMsg::Play => match self.playback.status {
                PlayStatus::Paused if self.barrier.is_none() => {
                    if self.playback.track_index.is_some() {
                        self.go_playing(self.resume_lead_ms());
                    }
                }
                PlayStatus::Stopped if !self.queue.is_empty() => self.start_track(0),
                _ => {}
            },
            ClientMsg::Pause => self.pause(),
            ClientMsg::Seek { position_ms } => {
                if self.playback.track_index.is_none() {
                    return;
                }
                let pos = match self.current_duration() {
                    Some(d) => position_ms.min(d),
                    None => position_ms,
                };
                match self.playback.status {
                    PlayStatus::Playing => {
                        let idx = self.playback.track_index.unwrap_or(0);
                        let timeout = self.cfg().seek_barrier_timeout;
                        self.begin_loading(idx, pos, timeout);
                    }
                    PlayStatus::Paused => {
                        self.playback.anchor_position_ms = pos;
                        self.playback.anchor_server_ms = now;
                        self.playback.version += 1;
                        if let Some(b) = &mut self.barrier {
                            b.version = self.playback.version;
                            b.ready.clear();
                        }
                        self.touch();
                    }
                    PlayStatus::Stopped => {}
                }
            }
            ClientMsg::Next { version } => {
                if !self.is_stale(version) && self.playback.track_index.is_some() {
                    self.advance();
                }
            }
            ClientMsg::Previous { version } => {
                if self.is_stale(version) {
                    return;
                }
                match self.playback.track_index {
                    Some(i) => {
                        if self.current_position(now) > PREVIOUS_RESTART_MS || i == 0 {
                            self.start_track(i);
                        } else {
                            self.start_track(i - 1);
                        }
                    }
                    None if !self.queue.is_empty() => self.start_track(self.queue.len() - 1),
                    None => {}
                }
            }
            ClientMsg::PlayTrack { track_id } => {
                if let Some(idx) = self.queue.iter().position(|t| t.id == track_id) {
                    self.start_track(idx);
                }
            }
            ClientMsg::Remove { track_id } => self.remove(track_id),
            ClientMsg::Move {
                track_id,
                new_index,
            } => self.move_track(track_id, new_index),
            ClientMsg::Ready { version } => {
                if let Some(b) = &mut self.barrier {
                    if b.version == version {
                        b.ready.insert(conn);
                    }
                }
                self.check_barrier();
            }
            ClientMsg::Status { loading, drift_ms } => {
                let sync = MemberSync {
                    loading,
                    drift_ms: drift_ms
                        .map(|d| d.clamp(-MAX_REPORTED_DRIFT_MS, MAX_REPORTED_DRIFT_MS)),
                };
                let Some(m) = self.members.iter_mut().find(|m| m.id == conn) else {
                    return;
                };
                if m.sync != sync {
                    m.sync = sync;
                    self.broadcast(&ServerMsg::Members {
                        list: self.members_list(),
                    });
                }
            }
            ClientMsg::Ended { version } => {
                if version == self.playback.version
                    && self.playback.track_index.is_some()
                    && self.playback.status != PlayStatus::Stopped
                {
                    self.advance();
                }
            }
        }
    }

    fn add(&mut self, conn: Uuid, url: &str) {
        let canonical = match parse_youtube_url(url) {
            Some(YoutubeRef::Video(id)) => watch_url(&id),
            Some(YoutubeRef::Playlist(id)) => playlist_url(&id),
            None => return self.error(conn, strings::NOT_YOUTUBE),
        };
        if self.queue.len() >= MAX_QUEUE {
            return self.error(conn, strings::QUEUE_FULL);
        }
        self.pending.retain(|_, (_, t)| t.elapsed() < RESOLVE_TTL);
        if self.pending.values().filter(|(c, _)| *c == conn).count() >= MAX_PENDING_PER_CONN {
            return self.error(conn, strings::TOO_MANY_PENDING);
        }
        let request_id = self.next_request_id;
        self.next_request_id += 1;
        self.pending.insert(request_id, (conn, Instant::now()));
        self.send_to(
            conn,
            &ServerMsg::ResolveRequest {
                request_id,
                url: canonical,
            },
        );
    }

    fn add_resolved(&mut self, conn: Uuid, request_id: u64, tracks: Vec<shared::TrackInfo>) {
        if self
            .radio_round
            .as_ref()
            .is_some_and(|r| r.request_id == request_id && r.waiting.contains(&conn))
        {
            return self.radio_answer(conn, request_id, radio::from_tracks(tracks));
        }
        match self.pending.get(&request_id) {
            Some((c, t)) if *c == conn && t.elapsed() < RESOLVE_TTL => {
                self.pending.remove(&request_id);
            }
            _ => return self.error(conn, strings::UNKNOWN_REQUEST),
        }
        let added_by = self.member_name(conn);
        let room_left = MAX_QUEUE.saturating_sub(self.queue.len());
        let valid: Vec<Track> = tracks
            .into_iter()
            .filter(|t| is_valid_video_id(&t.youtube_id))
            .map(|t| {
                let title = clamp_chars(&t.title, MAX_TITLE_CHARS);
                Track {
                    id: Uuid::new_v4(),
                    title: if title.is_empty() {
                        t.youtube_id.clone()
                    } else {
                        title
                    },
                    youtube_id: t.youtube_id,
                    duration_ms: t.duration_ms.filter(|d| *d > 0 && *d <= MAX_DURATION_MS),
                    added_by: added_by.clone(),
                }
            })
            .collect();
        let total_valid = valid.len();
        let new: Vec<Track> = valid.into_iter().take(room_left).collect();
        if new.is_empty() {
            let msg = if total_valid > 0 {
                strings::QUEUE_FULL
            } else {
                strings::NOTHING_ADDED
            };
            return self.error(conn, msg);
        }
        let first_new = self.queue.len();
        let count = new.len();
        self.queue.extend(new);
        self.touch();
        if count < total_valid {
            self.error(conn, &strings::truncated(count));
        }
        if self.playback.status == PlayStatus::Stopped {
            self.start_track(first_new);
        }
    }

    // ----- radio ----------------------------------------------------------------

    fn current_track(&self) -> Option<&Track> {
        self.playback.track_index.and_then(|i| self.queue.get(i))
    }

    /// Remembers the song leaving the player, and whether it was heard or
    /// skipped (for the room's vibe).
    fn note_current_end(&mut self) {
        if self.playback.status == PlayStatus::Stopped {
            return;
        }
        let Some(t) = self.current_track() else {
            return;
        };
        let pos = self.current_position(now_ms());
        let p = Played {
            youtube_id: t.youtube_id.clone(),
            human: t.added_by != strings::RADIO_ADDED_BY,
            heard: radio::was_heard(pos, t.duration_ms),
        };
        if self.played.len() >= MAX_PLAYED {
            self.played.pop_front();
        }
        self.played.push_back(p);
    }

    /// When the radio is on and the queue is about to run out (the current
    /// song is the last one) or already has, asks every radio member at once
    /// for songs that fit the room. Each member is asked at most once per
    /// queue end.
    fn maybe_fill_radio(&mut self) {
        if !self.radio || self.radio_round.is_some() || self.queue.len() >= MAX_QUEUE {
            return;
        }
        let Some(last) = self.queue.last().map(|t| t.id) else {
            return;
        };
        let at_end = match self.playback.track_index {
            Some(i) => i + 1 >= self.queue.len(),
            None => self.playback.status == PlayStatus::Stopped,
        };
        if !at_end {
            return;
        }
        if self.radio_for != Some(last) {
            self.radio_for = Some(last);
            self.radio_tried.clear();
        }
        let mut asked: Vec<Uuid> = self
            .members
            .iter()
            .filter(|m| m.radio && !self.radio_tried.contains(&m.id))
            .map(|m| m.id)
            .collect();
        if asked.is_empty() {
            return;
        }
        // Who gets the heaviest seeds goes round.
        let turn = self.radio_turn % asked.len();
        asked.rotate_left(turn);
        self.radio_turn = self.radio_turn.wrapping_add(1);

        let played: Vec<Played> = self.played.iter().cloned().collect();
        let upcoming = match self.playback.track_index {
            Some(i) => &self.queue[i.min(self.queue.len())..],
            None => &[][..],
        };
        let (mut vibe, avoid) = radio::vibe(&played, upcoming, strings::RADIO_ADDED_BY);
        if vibe.is_empty() {
            // Nothing heard yet: the last song is all there is.
            let last = &self.queue[self.queue.len() - 1..];
            vibe = radio::vibe(&[], last, strings::RADIO_ADDED_BY).0;
        }
        if vibe.is_empty() {
            return;
        }
        let request_id = self.next_request_id;
        self.next_request_id += 1;
        let n = asked.len();
        for (j, &conn) in asked.iter().enumerate() {
            self.radio_tried.insert(conn);
            let mine = radio::share(&vibe, j, n);
            // Old clients read `seeds`, newest (= heaviest) last.
            let seeds = mine.iter().rev().map(|s| s.youtube_id.clone()).collect();
            self.send_to(
                conn,
                &ServerMsg::RadioRequest {
                    request_id,
                    seeds,
                    vibe: mine,
                    avoid: avoid.clone(),
                },
            );
        }
        tracing::debug!(room = %self.name, request_id, members = n, "radio round");
        self.radio_round = Some(RadioRound {
            request_id,
            waiting: asked.into_iter().collect(),
            answers: Vec::new(),
            deadline: Instant::now() + self.cfg().radio_timeout,
        });
    }

    /// One member's suggestions. The round ends once everyone answered, or
    /// `radio_gather` after the first useful answer.
    fn radio_answer(&mut self, conn: Uuid, request_id: u64, songs: Vec<RadioCandidate>) {
        let gather = self.cfg().radio_gather;
        let Some(r) = &mut self.radio_round else {
            return;
        };
        if r.request_id != request_id || !r.waiting.remove(&conn) {
            return;
        }
        let useful = !songs.is_empty();
        r.answers.push(songs);
        if r.waiting.is_empty() {
            self.finish_radio();
        } else if useful {
            r.deadline = r.deadline.min(Instant::now() + gather);
        }
    }

    /// Merges what the members suggested and queues the best songs. An empty
    /// round is not shown to anyone.
    fn finish_radio(&mut self) {
        let Some(round) = self.radio_round.take() else {
            return;
        };
        if !self.radio {
            return;
        }
        let room_left = MAX_QUEUE.saturating_sub(self.queue.len());
        let mut avoid: HashSet<String> = self.queue.iter().map(|t| t.youtube_id.clone()).collect();
        avoid.extend(self.played.iter().map(|p| p.youtube_id.clone()));
        let last_channel = self
            .queue
            .last()
            .and_then(|t| self.radio_channels.get(&t.youtube_id))
            .cloned();
        let picked = radio::merge(
            &round.answers,
            &avoid,
            last_channel.as_deref(),
            RADIO_BATCH.min(room_left),
        );
        if picked.is_empty() {
            return;
        }
        let mut new = Vec::with_capacity(picked.len());
        for (t, channel) in picked {
            let title = clamp_chars(&t.title, MAX_TITLE_CHARS);
            if let Some(c) = channel {
                self.radio_channels.insert(t.youtube_id.clone(), c);
            }
            new.push(Track {
                id: Uuid::new_v4(),
                title: if title.is_empty() {
                    t.youtube_id.clone()
                } else {
                    title
                },
                youtube_id: t.youtube_id,
                duration_ms: t.duration_ms.filter(|d| *d > 0 && *d <= MAX_DURATION_MS),
                added_by: strings::RADIO_ADDED_BY.to_string(),
            });
        }
        let first_new = self.queue.len();
        self.queue.extend(new);
        let queued: HashSet<&str> = self.queue.iter().map(|t| t.youtube_id.as_str()).collect();
        self.radio_channels
            .retain(|id, _| queued.contains(id.as_str()));
        self.touch();
        if self.playback.status == PlayStatus::Stopped {
            self.start_track(first_new);
        }
    }

    /// Sets the duration of queued tracks that don't have one yet.
    fn set_duration(&mut self, youtube_id: &str, duration_ms: u64) {
        if duration_ms == 0 || duration_ms > MAX_DURATION_MS {
            return;
        }
        let mut changed = false;
        for t in self
            .queue
            .iter_mut()
            .filter(|t| t.youtube_id == youtube_id && t.duration_ms.is_none())
        {
            t.duration_ms = Some(duration_ms);
            changed = true;
        }
        if changed {
            self.touch();
        }
    }

    fn remove(&mut self, track_id: Uuid) {
        let Some(idx) = self.queue.iter().position(|t| t.id == track_id) else {
            return;
        };
        if self.playback.track_index == Some(idx) {
            self.note_current_end();
        }
        self.queue.remove(idx);
        self.touch();
        match self.playback.track_index {
            Some(cur) if idx < cur => self.playback.track_index = Some(cur - 1),
            Some(cur) if idx == cur => {
                if idx < self.queue.len() {
                    self.start_track(idx);
                } else {
                    self.stop();
                }
            }
            _ => {}
        }
    }

    fn move_track(&mut self, track_id: Uuid, new_index: usize) {
        let Some(idx) = self.queue.iter().position(|t| t.id == track_id) else {
            return;
        };
        let new_index = new_index.min(self.queue.len() - 1);
        if idx == new_index {
            return;
        }
        let current_id = self
            .playback
            .track_index
            .and_then(|i| self.queue.get(i))
            .map(|t| t.id);
        let t = self.queue.remove(idx);
        self.queue.insert(new_index, t);
        if let Some(cid) = current_id {
            self.playback.track_index = self.queue.iter().position(|t| t.id == cid);
        }
        self.touch();
    }
}

fn send(out: &mpsc::Sender<Out>, msg: &ServerMsg) {
    if let Ok(s) = serde_json::to_string(msg) {
        let _ = out.try_send(Out::Text(s.into()));
    }
}
