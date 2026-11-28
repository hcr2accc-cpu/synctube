//! Room radio: what the room has been listening to ("vibe"), and how the
//! members' suggestions are merged into the next songs. Pure functions; the
//! room keeps the state.

use std::collections::{HashMap, HashSet};

use shared::youtube::{is_valid_video_id, title_key};
use shared::{RadioCandidate, RadioSeed, Track, TrackInfo};

/// Most seeds the vibe is made of.
pub const MAX_SEEDS: usize = 8;
/// A vibe keeps at least this many songs people chose, when there are any,
/// so the radio does not drift off on its own picks.
const MIN_HUMAN_SEEDS: usize = 2;
/// Each older song counts this much less than the one after it.
const DECAY: f64 = 0.88;
/// Most songs sent as `avoid`.
pub const MAX_AVOID: usize = 300;
/// Most suggestions read from one member.
pub const MAX_CANDIDATES: usize = 25;
/// A song counts as heard once it played this long (or 40 % of it).
pub const HEARD_MS: u64 = 30_000;

/// A song that left the player.
#[derive(Debug, Clone)]
pub struct Played {
    pub youtube_id: String,
    /// Someone added it (not the radio).
    pub human: bool,
    /// It was listened to, not skipped right away.
    pub heard: bool,
}

/// Whether a song that stopped at `pos_ms` was listened to.
pub fn was_heard(pos_ms: u64, duration_ms: Option<u64>) -> bool {
    pos_ms >= HEARD_MS || duration_ms.is_some_and(|d| d > 0 && pos_ms * 10 >= d * 4)
}

/// The room's vibe: the songs to look for similar ones to, heaviest first,
/// and the songs not to suggest (already played or queued).
///
/// Songs people added count most, newer ones more; radio songs that were
/// listened to count a little; radio songs that were skipped are not seeds.
pub fn vibe(
    played: &[Played],
    upcoming: &[Track],
    radio_name: &str,
) -> (Vec<RadioSeed>, Vec<String>) {
    // Oldest first: what was played, then the current and upcoming songs.
    let seq = played
        .iter()
        .map(|p| (p.youtube_id.as_str(), p.human, p.heard))
        .chain(
            upcoming
                .iter()
                .map(|t| (t.youtube_id.as_str(), t.added_by != radio_name, true)),
        );
    let seq: Vec<(&str, bool, bool)> = seq.collect();

    let mut weights: HashMap<&str, (f64, bool)> = HashMap::new();
    let mut order: Vec<&str> = Vec::new();
    let mut avoid: Vec<String> = Vec::new();
    let mut avoided: HashSet<&str> = HashSet::new();
    for (k, &(id, human, heard)) in seq.iter().rev().enumerate() {
        if avoided.insert(id) && avoid.len() < MAX_AVOID {
            avoid.push(id.to_string());
        }
        let base = match (human, heard) {
            (true, true) => 1.0,
            (true, false) => 0.35,
            (false, true) => 0.3,
            (false, false) => continue,
        };
        if !is_valid_video_id(id) {
            continue;
        }
        let e = weights.entry(id).or_insert_with(|| {
            order.push(id);
            (0.0, false)
        });
        e.0 += base * DECAY.powi(k as i32);
        e.1 |= human;
    }
    let mut all: Vec<(&str, f64, bool)> = order
        .into_iter()
        .map(|id| (id, weights[id].0, weights[id].1))
        .collect();
    all.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(b.0)));
    let mut seeds: Vec<(&str, f64, bool)> = all.iter().take(MAX_SEEDS).copied().collect();
    let humans = seeds.iter().filter(|s| s.2).count();
    if humans < MIN_HUMAN_SEEDS {
        let extra: Vec<_> = all
            .iter()
            .skip(MAX_SEEDS)
            .filter(|s| s.2)
            .take(MIN_HUMAN_SEEDS - humans)
            .copied()
            .collect();
        for e in extra {
            // Replace the lightest radio seed.
            if let Some(pos) = seeds.iter().rposition(|s| !s.2) {
                seeds[pos] = e;
            }
        }
        seeds.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(b.0)));
    }
    let max = seeds.first().map_or(1.0, |s| s.1).max(f64::MIN_POSITIVE);
    let seeds = seeds
        .into_iter()
        .map(|(id, w, _)| RadioSeed {
            youtube_id: id.to_string(),
            weight: ((w / max) * 1000.0).round().clamp(1.0, 1000.0) as u32,
        })
        .collect();
    (seeds, avoid)
}

/// Splits the vibe among the members who are asked, so they look up
/// different mixes: member `j` of `n` gets seeds `j`, `j + n`, …
pub fn share(seeds: &[RadioSeed], j: usize, n: usize) -> Vec<RadioSeed> {
    if seeds.is_empty() || n == 0 {
        return Vec::new();
    }
    let mine: Vec<RadioSeed> = seeds.iter().skip(j).step_by(n).cloned().collect();
    if mine.is_empty() {
        vec![seeds[j % seeds.len()].clone()]
    } else {
        mine
    }
}

/// An old client's answer (plain tracks, best first) as suggestions.
pub fn from_tracks(tracks: Vec<TrackInfo>) -> Vec<RadioCandidate> {
    tracks
        .into_iter()
        .enumerate()
        .map(|(i, track)| RadioCandidate {
            track,
            channel: None,
            score: 1000u32.saturating_sub(40 * i as u32),
        })
        .collect()
}

struct Pick {
    track: TrackInfo,
    channel: Option<String>,
    score: f64,
    by: HashSet<usize>,
}

/// Merges the members' suggestions into at most `batch` songs.
///
/// A song several members suggest rises above one only a single member
/// likes. Each member gets at least one of their songs in when they have
/// one (fairness), no channel comes twice, and `last_channel` (the song
/// before) is not repeated right away.
pub fn merge(
    answers: &[Vec<RadioCandidate>],
    avoid: &HashSet<String>,
    last_channel: Option<&str>,
    batch: usize,
) -> Vec<(TrackInfo, Option<String>)> {
    let mut picks: Vec<Pick> = Vec::new();
    let mut by_id: HashMap<String, usize> = HashMap::new();
    let mut by_title: HashMap<String, usize> = HashMap::new();
    for (m, answer) in answers.iter().enumerate() {
        for c in answer.iter().take(MAX_CANDIDATES) {
            let id = &c.track.youtube_id;
            if !is_valid_video_id(id) || avoid.contains(id) {
                continue;
            }
            let key = title_key(&c.track.title);
            let idx = match by_id.get(id).or_else(|| by_title.get(&key)) {
                Some(&i) => i,
                None => {
                    picks.push(Pick {
                        track: c.track.clone(),
                        channel: None,
                        score: 0.0,
                        by: HashSet::new(),
                    });
                    picks.len() - 1
                }
            };
            by_id.insert(id.clone(), idx);
            if !key.is_empty() {
                by_title.entry(key).or_insert(idx);
            }
            let p = &mut picks[idx];
            if p.channel.is_none() {
                p.channel = c.channel.as_ref().map(|s| s.to_lowercase());
            }
            if p.by.insert(m) {
                p.score += f64::from(c.score.min(1000)) / 1000.0;
            }
        }
    }
    let total = |p: &Pick| p.score * (1.0 + 0.5 * (p.by.len().saturating_sub(1)) as f64);
    let mut order: Vec<usize> = (0..picks.len()).collect();
    order.sort_by(|&a, &b| {
        total(&picks[b])
            .total_cmp(&total(&picks[a]))
            .then_with(|| picks[a].track.youtube_id.cmp(&picks[b].track.youtube_id))
    });

    let mut chosen: Vec<usize> = Vec::new();
    let mut channels: HashSet<String> = last_channel.map(str::to_lowercase).into_iter().collect();
    let fits = |i: usize, chosen: &[usize], channels: &HashSet<String>| {
        !chosen.contains(&i)
            && picks[i]
                .channel
                .as_ref()
                .is_none_or(|c| !channels.contains(c))
    };
    let take = |i: usize, chosen: &mut Vec<usize>, channels: &mut HashSet<String>| {
        chosen.push(i);
        if let Some(c) = &picks[i].channel {
            channels.insert(c.clone());
        }
    };
    // Everyone's best song first, then the rest by score.
    for m in 0..answers.len() {
        if chosen.len() >= batch {
            break;
        }
        if let Some(&i) = order
            .iter()
            .find(|&&i| picks[i].by.contains(&m) && fits(i, &chosen, &channels))
        {
            take(i, &mut chosen, &mut channels);
        }
    }
    for &i in &order {
        if chosen.len() >= batch {
            break;
        }
        if fits(i, &chosen, &channels) {
            take(i, &mut chosen, &mut channels);
        }
    }
    // Too few distinct channels: better the same artist twice than silence.
    for &i in &order {
        if chosen.len() >= batch {
            break;
        }
        if !chosen.contains(&i) {
            chosen.push(i);
        }
    }
    chosen.sort_by(|&a, &b| total(&picks[b]).total_cmp(&total(&picks[a])));
    chosen
        .into_iter()
        .map(|i| (picks[i].track.clone(), picks[i].channel.clone()))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use uuid::Uuid;

    fn id(c: char) -> String {
        std::iter::repeat_n(c, 11).collect()
    }

    fn played(c: char, human: bool, heard: bool) -> Played {
        Played {
            youtube_id: id(c),
            human,
            heard,
        }
    }

    fn track(c: char, by: &str) -> Track {
        Track {
            id: Uuid::new_v4(),
            youtube_id: id(c),
            title: format!("song {c}"),
            duration_ms: Some(200_000),
            added_by: by.into(),
        }
    }

    fn cand(c: char, score: u32, channel: &str) -> RadioCandidate {
        RadioCandidate {
            track: TrackInfo {
                youtube_id: id(c),
                title: format!("song {c}"),
                duration_ms: Some(200_000),
            },
            channel: Some(channel.into()),
            score,
        }
    }

    #[test]
    fn heard_after_thirty_seconds_or_forty_percent() {
        assert!(!was_heard(5_000, Some(200_000)));
        assert!(was_heard(30_000, None));
        assert!(was_heard(20_000, Some(40_000)));
        assert!(!was_heard(0, Some(0)));
    }

    #[test]
    fn vibe_keeps_people_songs_and_drops_skipped_radio() {
        let mut p = vec![played('a', true, true), played('b', true, true)];
        for c in ['c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k'] {
            p.push(played(c, false, true));
        }
        p.push(played('s', false, false));
        let (seeds, avoid) = vibe(&p, &[track('z', "Radio")], "Radio");
        let ids: Vec<&str> = seeds.iter().map(|s| s.youtube_id.as_str()).collect();
        assert!(seeds.len() <= MAX_SEEDS);
        // The people's songs stay in even after many radio songs.
        assert!(ids.contains(&id('a').as_str()) && ids.contains(&id('b').as_str()));
        assert!(!ids.contains(&id('s').as_str()));
        assert!(avoid.contains(&id('s')) && avoid.contains(&id('z')));
        assert_eq!(seeds[0].weight, 1000);
    }

    #[test]
    fn vibe_favours_newer_songs_people_chose() {
        let p = vec![played('a', true, true), played('b', true, true)];
        let (seeds, _) = vibe(&p, &[], "Radio");
        assert_eq!(seeds[0].youtube_id, id('b'));
        assert!(seeds[1].weight < 1000);
    }

    #[test]
    fn share_spreads_seeds() {
        let (seeds, _) = vibe(
            &[
                played('a', true, true),
                played('b', true, true),
                played('c', true, true),
            ],
            &[],
            "Radio",
        );
        assert_eq!(share(&seeds, 0, 2).len(), 2);
        assert_eq!(share(&seeds, 1, 2).len(), 1);
        assert_eq!(share(&seeds, 4, 5).len(), 1);
    }

    #[test]
    fn merge_prefers_songs_several_members_like() {
        let a = vec![cand('x', 1000, "X"), cand('y', 700, "Y")];
        let b = vec![cand('q', 1000, "Q"), cand('y', 700, "Y")];
        let out = merge(&[a, b], &HashSet::new(), None, 5);
        assert_eq!(out[0].0.youtube_id, id('y'));
        assert_eq!(out.len(), 3);
    }

    #[test]
    fn merge_is_fair_varied_and_skips_avoided() {
        let a = vec![
            cand('a', 1000, "Same"),
            cand('b', 990, "Same"),
            cand('c', 980, "Other"),
            cand('d', 970, "Last"),
        ];
        let b = vec![cand('e', 100, "Quiet")];
        let avoid: HashSet<String> = [id('c')].into_iter().collect();
        let out = merge(&[a, b], &avoid, Some("last"), 3);
        let ids: Vec<String> = out.iter().map(|o| o.0.youtube_id.clone()).collect();
        assert!(ids.contains(&id('e')), "every member gets a song in");
        assert!(!ids.contains(&id('c')));
        // One per channel first: a, e, then b fills in (only "Same" and "Last" left).
        assert_eq!(ids.len(), 3);
        assert!(ids.contains(&id('a')));
    }

    #[test]
    fn merge_folds_versions_of_the_same_song() {
        let mut v = cand('b', 900, "B");
        v.track.title = "Song A (Official Video)".into();
        let mut a = cand('a', 1000, "A");
        a.track.title = "Song A".into();
        let out = merge(&[vec![a], vec![v]], &HashSet::new(), None, 5);
        assert_eq!(out.len(), 1);
    }
}
