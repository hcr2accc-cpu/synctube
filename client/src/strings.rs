//! All user-facing client strings (Serbian, Latin script). Change them here.

pub const APP_TITLE: &str = "SyncTube";

// Connect screen
pub const PASSWORD_HINT: &str = "Ako soba ima lozinku";
pub const CONNECT_HEADING: &str = "Poveži se sa ekipom";
pub const SERVER_URL: &str = "Adresa servera";
pub const ROOM: &str = "Soba";
pub const PASSWORD: &str = "Lozinka (opciono)";
pub const NICKNAME: &str = "Nadimak";
pub const CONNECT: &str = "Poveži se";
pub const SOLO_BUTTON: &str = "Slušaj sam (bez servera)";
pub const SOLO_ROOM_NAME: &str = "Slušaj sam";
pub const SOLO_PILL: &str = "Lokalni režim · bez servera";
pub const SOLO_STATUS: &str = "Slušaš sam";
pub const SOLO_IN_ROOM: &str = "Sam u sobi · bez usklađivanja";
pub const SOLO_SYNC_NOTE: &str =
    "Sam si u sobi — muzika ide direktno, bez usklađivanja i čekanja. Sinhronizacija se uključuje sama čim uđe još neko.";
pub const SOLO_RADIO_OFF: &str = "Radio: kad red stane, sam dodajem slične pesme.";
pub const SOLO_RADIO_ON: &str = "Radio je uključen. Klik ga gasi.";
pub const OR_DIVIDER: &str = "ili";
pub const CANCEL: &str = "Otkaži";
pub const FILL_ALL: &str = "Popuni adresu servera, sobu i nadimak.";
pub const NORMALIZE: &str = "Ujednači jačinu";
pub const NORMALIZE_ON: &str =
    "Uključeno: sve pesme sviraju približno jednako glasno. Klikni da isključiš.";
pub const NORMALIZE_OFF: &str =
    "Isključeno: pesme sviraju originalnom jačinom. Klikni da uključiš.";
pub const RECENT_ROOMS: &str = "Nedavne sobe";
pub const RECENT_JOIN: &str = "Klikni da uđeš ponovo";
pub const RECENT_FORGET: &str = "Ukloni sa liste";
pub const BAD_SERVER_URL: &str = "Adresa servera mora početi sa ws:// ili wss://";

// Connection status
pub const CONNECTING: &str = "Povezivanje…";
pub const WAKING_SERVER: &str = "Budim server… (prvo povezivanje može trajati do minut)";
pub const CONNECTED: &str = "Povezano";
pub const RECONNECTING: &str = "Veza je prekinuta, ponovno povezivanje";
pub const SERVER_UNREACHABLE: &str = "Server nije dostupan. Proveri adresu i pokušaj ponovo.";
pub const OFFLINE: &str = "Nije povezano";

// Room screen
pub const LEAVE: &str = "Izađi";
pub const NOTHING_PLAYING: &str = "Ništa ne svira. Dodaj YouTube link ispod.";
pub const PASTE_LINK: &str = "Nalepi YouTube link ili ukucaj šta tražiš";
pub const SEARCH: &str = "Traži";
pub const SEARCH_TITLE: &str = "Pretraga";
pub const BACK_TO_QUEUE: &str = "Nazad na red";
pub const ADD_TO_QUEUE: &str = "Dodaj u red";
pub const IN_QUEUE: &str = "Već je u redu";
pub const SEARCHING: &str = "Tražim na YouTube-u…";
pub const SEARCH_NOTHING: &str = "Ništa nije pronađeno.";
pub const SEARCH_HINT: &str = "dupli klik ili + dodaje pesmu u red";
pub const ADD: &str = "Dodaj";
pub const ADDING: &str = "Učitavam link…";
pub const QUEUE: &str = "Red pesama";
pub const QUEUE_EMPTY: &str = "Red je prazan.";
pub const MEMBERS: &str = "U sobi";
pub const VOLUME: &str = "Jačina";
pub const ADDED_BY: &str = "dodao/la";
pub const PREVIOUS: &str = "Prethodna";
pub const NEXT: &str = "Sledeća";
pub const PLAY: &str = "Pusti";
pub const PAUSE: &str = "Pauza";
pub const REMOVE: &str = "Ukloni iz reda";
pub const MOVE_UP: &str = "Pomeri gore";
pub const MOVE_DOWN: &str = "Pomeri dole";
pub const PLAY_THIS: &str = "Pusti ovu pesmu";
pub const YOU: &str = "(ti)";

// Playback/sync status
pub const PHASE_RESOLVING: &str = "Pripremam pesmu…";
pub const PHASE_BUFFERING: &str = "Baferovanje…";
pub const PHASE_WAITING: &str = "Čekam ostale…";
pub const PHASE_STARTING: &str = "Krećemo…";
pub const PHASE_PAUSED: &str = "Pauzirano";
pub const PHASE_STOPPED: &str = "Zaustavljeno";
pub const SYNCED: &str = "Sinhronizovano";
pub const SYNCING: &str = "Usklađujem";
pub const CLOCK_SYNCING: &str = "Usklađujem sat…";

// Errors / toasts
pub const RESOLVE_FAILED: &str = "Ne mogu da učitam pesmu sa YouTube-a.";
pub const SEARCH_FAILED: &str = "Pretraga nije uspela.";
pub const RESOLVE_TIMEOUT: &str = "YouTube predugo ne odgovara.";
pub const NOT_YOUTUBE: &str = "To nije ispravan YouTube link.";
pub const NOTHING_FOUND: &str = "Na tom linku nema pesama.";
pub const YTDLP_MISSING: &str = "yt-dlp nije pronađen.";
pub const MPV_MISSING: &str = "mpv nije pronađen.";
pub const MPV_INSTALL_LINUX: &str = "mpv nije instaliran. Instaliraj ga (Ubuntu/Debian: sudo apt install mpv, Fedora: sudo dnf install mpv, Arch: sudo pacman -S mpv) pa klikni „Pokušaj ponovo“.";
pub const MPV_RESTARTED: &str = "Plejer se srušio, ponovo ga pokrećem.";
pub const SKIPPING_BROKEN: &str = "Pesma ne može da se pusti, prelazim na sledeću:";

// Dependencies / about
pub const DEPS_HEADING: &str = "Preuzimam potrebne alate";
pub const DEPS_EXPLAIN: &str =
    "Samo pri prvom pokretanju: yt-dlp i mpv se preuzimaju sa zvaničnih GitHub stranica.";
pub const DEPS_FAILED: &str = "Preuzimanje nije uspelo:";
pub const RETRY: &str = "Pokušaj ponovo";
pub const DEP_WAITING: &str = "čeka";
pub const DEP_DOWNLOADING: &str = "preuzimam";
pub const DEP_EXTRACTING: &str = "raspakujem";
pub const DEP_VERIFYING: &str = "proveravam";
pub const DEP_DONE: &str = "spremno";
pub const ABOUT: &str = "O programu";
pub const YTDLP_VERSION: &str = "yt-dlp verzija";
pub const YTDLP_UPDATING: &str = "proveravam ažuriranja…";
pub const APP_VERSION: &str = "Verzija";
pub const FAKE_AUDIO: &str = "Simulirani zvuk (--fake-audio)";

pub const NOW_PLAYING: &str = "Sada svira";
pub const SEEK_HINT: &str = "Klikni da premotaš";
pub const QUEUE_FULL_HINT: &str = "Klikni na pesmu da je pustiš.";
pub const DEPS_CHECKING: &str = "Pokrećem…";
pub const SERVER_URL_HINT: &str = "wss://…onrender.com/ws";
pub const MISSING_TOOLS_PLAYBACK: &str = "Bez yt-dlp i mpv nema zvuka.";

// Redesigned UI
pub const ADVANCED: &str = "Napredno";
pub const ROOM_HINT: &str = "npr. ekipa";
pub const NICK_HINT: &str = "kako da te zovu";
pub const NOTHING_PLAYING_TITLE: &str = "Ništa ne svira";
pub const NOTHING_PLAYING_HINT: &str = "Potraži pesmu ili nalepi YouTube link ispod.";
pub const PASTE_HINT: &str =
    "Enter dodaje link ili traži · Ctrl+V dodaje link · Razmak pušta/pauzira · Strelice +/-5 s · M utišava";
pub const SEARCH_QUEUE: &str = "Pretraži red…";
pub const SHUFFLE: &str = "Izmešaj pesme koje tek dolaze";
pub const SHUFFLE_STOP: &str = "Mešanje u toku — klik za prekid";
pub const UPDATE_BUTTON: &str = "Ažuriraj";
pub const UPDATE_RESTARTING: &str = "Pokrećem novu verziju.";
pub const UPDATE_MANUAL: &str = "Skini je ručno";
pub fn update_available(tag: &str) -> String {
    format!("Stigla je nova verzija {tag}.")
}
pub fn update_downloading(tag: &str, percent: Option<u64>) -> String {
    match percent {
        Some(p) => format!("Skidam {tag}… {p} %"),
        None => format!("Skidam {tag}…"),
    }
}
pub fn update_installing(tag: &str) -> String {
    format!("Instaliram {tag}…")
}
pub fn update_failed(e: &str) -> String {
    format!("Ažuriranje nije uspelo: {e}")
}
pub const RADIO_OFF: &str = "Radio: kad red stane, sam dodajem slične pesme. Važi za celu sobu.";
pub const RADIO_ON: &str = "Radio je uključen za celu sobu. Klik ga gasi.";
pub const SHUFFLED: &str = "Pesme koje tek dolaze su izmešane";
pub const CLEAR_QUEUE: &str = "Obriši sve pesme iz sobe";
pub const CLEAR_STOP: &str = "Brisanje u toku — klik za prekid";
pub const CLEAR_TITLE: &str = "Obrisati ceo red?";
pub const CLEAR_CONFIRM: &str = "Obriši sve";
pub const QUEUE_CLEARED: &str = "Red je obrisan";
pub const JUMP_TO_CURRENT: &str = "Idi na trenutnu pesmu";
pub const PLAY_NEXT: &str = "Pusti posle trenutne";
pub const DOUBLE_CLICK_HINT: &str = "prevuci za redosled · klik na sliku pušta";
pub const LOADING_PLAYLIST: &str = "Učitavam plejlistu…";
pub const LOADING_TRACK: &str = "Učitavam pesmu…";
pub const QUEUE_EMPTY_TITLE: &str = "Red je prazan";
pub const QUEUE_EMPTY_HINT: &str =
    "Možeš da dodaš i celu YouTube plejlistu. Nalepi link pomoću Ctrl+V.";
pub const NO_MATCHES: &str = "Nijedna pesma ne odgovara pretrazi.";
pub const SYNC_TITLE: &str = "Sinhronizacija";
pub const STATUS: &str = "Status";
pub const PING: &str = "Ping";
pub const DRIFT: &str = "Odstupanje";
pub const CLOCK: &str = "Sat";
pub const CLOCK_OK: &str = "usklađen";
pub const MUTE: &str = "Isključi zvuk";
pub const UNMUTE: &str = "Uključi zvuk";
pub const IDLE: &str = "Spremno";

// Sync dots (after a person's name)
pub const DOT_SYNCED: &str = "u taktu";
pub const DOT_LOADING: &str = "učitava";
pub const DOT_WAITING: &str = "čeka";

/// "žuri 120 ms" (ahead) / "kasni 120 ms" (behind).
pub fn dot_drift(ms: i32) -> String {
    if ms > 0 {
        format!("žuri {ms} ms")
    } else {
        format!("kasni {} ms", -ms)
    }
}

// Search modes
pub const SEARCH_SONGS: &str = "Pesme";
pub const SEARCH_PLAYLISTS: &str = "Plejliste";
pub const PLAYLIST_TAG: &str = "plejlista";
pub const SEARCH_HINT_PLAYLISTS: &str = "dupli klik ili + dodaje celu plejlistu u red";
pub const ADD_PLAYLIST: &str = "Dodaj celu plejlistu u red";

// My playlists and recommendations
pub const TAB_FOR_YOU: &str = "Za tebe";
pub const BACK: &str = "Nazad";
pub const MY_PLAYLISTS: &str = "Moje plejliste";
pub const NEW_PLAYLIST: &str = "Nova plejlista";
pub const NEW_PLAYLIST_HINT: &str = "ime nove plejliste";
pub const CREATE: &str = "Napravi";
pub const SAVE: &str = "Sačuvaj";
pub const RENAME: &str = "Preimenuj";
pub const DELETE_PLAYLIST: &str = "Obriši plejlistu";
pub const DELETE: &str = "Obriši";
pub const NO_PLAYLISTS: &str = "Još nemaš nijednu. Napravi je ovde ili sačuvaj pesmu iz reda.";
pub const PLAYLIST_EMPTY: &str = "Plejlista je prazna";
pub const PLAYLIST_EMPTY_HINT: &str =
    "Pesme dodaješ dugmetom sa listom: u redu, u pretrazi ili kod pesme koja svira.";
pub const ADD_ALL: &str = "Dodaj sve u red";
pub const SAVE_TO_PLAYLIST: &str = "Dodaj u moju plejlistu";
pub const SAVE_YT_PLAYLIST: &str = "Sačuvaj celu u moju plejlistu";
pub const ALREADY_SAVED: &str = "već je tu";
pub const REMOVE_FROM_PLAYLIST: &str = "Ukloni iz plejliste";
pub const RECOMMENDED: &str = "Preporučeno";
pub const REFRESH: &str = "Osveži";
pub const CLEAR_HISTORY: &str = "Obriši istoriju slušanja";
pub const CLEAR_HISTORY_TITLE: &str = "Obrisati istoriju slušanja?";
pub const CLEAR_HISTORY_EXPLAIN: &str = "Preporuke kreću od nule. Plejliste ostaju.";
pub const RECS_LOADING: &str = "Tražim slične pesme…";
pub const RECS_EMPTY: &str = "Još nema preporuka";
pub const RECS_EMPTY_HINT: &str =
    "Slušaj pesme u sobi ili ih sačuvaj u svoju plejlistu, pa klikni Osveži.";
pub const RECS_FAILED: &str = "YouTube nije vratio slične pesme.";
pub const IMPORTING: &str = "Učitavam pesme sa plejliste…";
pub const PLAYLIST_SAVE_FAILED: &str = "Plejlista nije sačuvana na disk:";

pub fn delete_playlist_title(name: &str) -> String {
    format!("Obrisati plejlistu „{name}“?")
}

pub fn delete_playlist_explain(n: usize) -> String {
    format!("U njoj je {}. Ovo ne može da se poništi.", songs(n))
}

/// What happened after saving songs to a playlist.
pub fn saved_to(name: &str, added: usize, no_room: usize) -> String {
    if no_room > 0 {
        format!("„{name}“ je puna. Sačuvano: {added}, bez mesta: {no_room}.")
    } else if added == 0 {
        format!("Već je u plejlisti „{name}“")
    } else {
        format!("Sačuvano u „{name}“: {}", songs(added))
    }
}

// Settings
pub const SETTINGS: &str = "Podešavanja";
pub const SETTINGS_TAB_AUDIO: &str = "Zvuk i video";
pub const SETTINGS_TAB_ACCOUNT: &str = "YouTube nalog";
pub const SETTINGS_TAB_SYNC: &str = "Sinhronizacija";
pub const SETTINGS_SYNC_SOLO_NOTE: &str =
    "U „Slušaj sam“ režimu nema sinhronizacije — ova podešavanja važe kad slušaš sa ekipom u sobi.";
pub const CLOSE: &str = "Zatvori";
pub const EQ_TITLE: &str = "Ekvilajzer";
pub const EQ_HINT: &str = "Prevuci klizač · dupli klik vraća na 0 dB · menja se samo kod tebe";
pub const EQ_RESET: &str = "Resetuj";
pub const EQ_CUSTOM: &str = "Prilagođeno";
pub const VIDEO_TITLE: &str = "Video režim";
pub const VIDEO_EXPLAIN: &str =
    "Prikazuje spot u aplikaciji, uporedo sa muzikom (dupli klik na video = ceo ekran, Esc za izlaz).";
pub const VIDEO_FULL_HINT: &str = "Dupli klik = ceo ekran";
pub const EXIT_FULLSCREEN: &str = "Izađi iz celog ekrana (Esc)";
pub const LOW_LATENCY_TITLE: &str = "Niska latencija";
pub const LOW_LATENCY_EXPLAIN: &str = "Sat se meri 4 puta u sekundi, a odstupanje se proverava 5 puta u sekundi i ispravlja već od 3 ms (umesto od 50 ms). Troši malo više interneta i procesora, a tempo pesme se ponekad čujno ubrza ili uspori na trenutak.";
pub const AUDIO_OFFSET_TITLE: &str = "Kašnjenje zvuka";
pub const AUDIO_OFFSET_EXPLAIN: &str = "Ako tvoj zvuk kasni za ostalima (npr. Bluetooth slušalice), pomeri udesno dok se ne poklopi. Važi samo za ovaj uređaj.";
pub const LOGIN_TITLE: &str = "YouTube nalog";
pub const LOGIN_EXPLAIN: &str = "Koristi tvoju YouTube prijavu. Sa njom se puštaju pesme ograničene na 18+ (ako je nalogu potvrđeno da je punoletan), a sa YouTube Premium nalogom zvuk je u boljem kvalitetu (256 kbps) kad ga pesma ima. Važi samo za tebe; ostali u sobi slušaju sa svojim nalogom ili bez njega.";
pub const LOGIN_HINT: &str = "Prijavi se na youtube.com u tom browseru. SyncTube prijavu čita sam, i dok je browser otvoren.";
pub const COOKIES_PILL: &str = "Brave / Chrome / Edge";
pub const COOKIES_FILE_PILL: &str = "Iz fajla (cookies.txt)";
pub const COOKIES_WHY: &str = "Iz Brave-a, Chrome-a i Edge-a prijava se na Windows-u ne može pročitati direktno, pa je uvoziš iz fajla:";
pub const COOKIES_STEPS: &str = "1. U browser dodaj dodatak „Get cookies.txt LOCALLY“ (Chrome Web Store).\n2. U podešavanjima dodatka uključi „Allow in Private“ (dozvoli u privatnom prozoru).\n3. Otvori privatni prozor (Ctrl+Shift+N), u njemu se prijavi na youtube.com, klikni na dodatak pa na „Export“. Fajl se sačuva u Preuzimanja (Downloads).\n4. Zatvori privatni prozor, pa klikni „Uvezi iz Preuzimanja“ ili prevuci fajl ovde.\nPrivatni prozor je važan: YouTube menja prijavu u otvorenom browseru, pa izvezena prijava iz običnog prozora brzo prestane da važi. Uvozi se samo YouTube prijava; posle uvoza obriši fajl iz Preuzimanja. Kad prijava istekne, ponovi korake 3 i 4.";
pub const COOKIES_IMPORT: &str = "Uvezi iz Preuzimanja";
pub const COOKIES_REMOVE: &str = "Ukloni uvezenu prijavu";
pub const COOKIES_IMPORTED: &str = "Prijava je uvezena.";
pub const COOKIES_NOT_IMPORTED: &str =
    "Prijava još nije uvezena. Izvezi cookies.txt sa youtube.com i klikni „Uvezi iz Preuzimanja“.";
pub const COOKIES_NOT_FOUND: &str = "U Preuzimanjima nema fajla sa kolačićima (ime mu sadrži „cookies“ i završava se na .txt). Izvezi ga dodatkom sa youtube.com.";
pub const COOKIES_NO_YOUTUBE: &str =
    "U fajlu nema YouTube kolačića. Izvezi ga dok je otvoren youtube.com.";
pub const COOKIES_SIGNED_OUT: &str =
    "Fajl je izvezen bez prijave. Prijavi se na youtube.com pa ga izvezi ponovo.";
pub const COOKIES_UNREADABLE: &str = "Ne mogu da pročitam uvezeni fajl. Izvezi ga ponovo i uvezi.";
pub const COOKIES_EXPIRED: &str = "Uvezena prijava je istekla ili nije važeća. Izvezi cookies.txt ponovo, u privatnom prozoru (koraci gore), pa ga uvezi.";
pub const LOGIN_CHECK: &str = "Proveri prijavu";
pub const JS_INSTALLING: &str =
    "Preuzimam Deno (oko 40 MB), JavaScript program koji YouTube traži uz prijavu…";
pub const JS_FAILED: &str = "Deno (JavaScript program koji YouTube traži uz prijavu) nije preuzet. Dok ga nema, pesme idu bez prijave.";
pub const JS_MISSING: &str = "Nedostaje Deno, JavaScript program koji YouTube traži uz prijavu. Proveri internet pa probaj ponovo.";
pub const LOGIN_CHECKING: &str = "Proveravam prijavu i Premium…";
pub const LOGIN_OK: &str = "Prijava radi.";
pub const LOGIN_OK_PREMIUM: &str = "Prijava radi · YouTube Premium (256 kbps)";
pub const LOGIN_OK_STANDARD: &str = "Prijava radi · 18+ otključano (standardni zvuk)";
pub const LOGIN_FAILED: &str = "Prijava ne radi:";
pub const LOGIN_FIREFOX_EASY: &str = "Najlakše · bez dodatka";
pub const WIZARD_STEP1_TITLE: &str = "1. Dodaj besplatan dodatak u browser (samo jednom)";
pub const WIZARD_STEP1_DESC: &str =
    "Otvori Chrome Web Store, klikni „Add“, zatim u podešavanjima dodatka uključi „Allow in Private“.";
pub const WIZARD_OPEN_EXT: &str = "Otvori dodatak";
pub const WIZARD_STEP2_TITLE: &str = "2. Prijavi se na YouTube u privatnom prozoru i klikni Export";
pub const WIZARD_STEP2_DESC: &str =
    "Prijavi se na youtube.com, klikni na dodatak pa „Export“, zatim zatvori privatni prozor. SyncTube sam hvata fajl iz Preuzimanja!";
pub const WIZARD_OPEN_YT: &str = "Otvori YouTube privatno";
pub const WIZARD_WATCHING: &str =
    "Čekam izvoz iz Preuzimanja… čim klikneš Export, uvozim automatski.";
pub const WIZARD_WATCH_START: &str = "Automatski čekaj izvoz";
pub const WIZARD_WATCH_STOP: &str = "Zaustavi čekanje";
pub const WIZARD_AUTO_DELETE: &str = "Automatski obriši fajl iz Preuzimanja posle uvoza";
pub const WIZARD_DROP_HINT: &str = "Ili prevuci cookies.txt direktno u ovaj prozor.";
pub const COOKIES_IMPORTED_DELETED: &str =
    "Prijava je uvezena i privremeni fajl je obrisan iz Preuzimanja.";
pub const LOGIN_NOT_SET: &str = "Nije izabran browser.";
pub const LOGIN_UNREADABLE: &str = "Ne mogu da pročitam prijavu iz ovog browsera. Zatvori ga pa probaj ponovo, ili izaberi Firefox.";
pub const LOGIN_SIGNED_OUT: &str =
    "U ovom browseru nisi prijavljen na YouTube. Prijavi se na youtube.com pa probaj ponovo.";

pub const ON: &str = "Uključeno";
pub const OFF: &str = "Isključeno";

/// "1 pesma", "3 pesme", "7 pesama".
pub fn songs(n: usize) -> String {
    let word = if n % 10 == 1 && n % 100 != 11 {
        "pesma"
    } else if (2..=4).contains(&(n % 10)) && !(12..=14).contains(&(n % 100)) {
        "pesme"
    } else {
        "pesama"
    };
    format!("{n} {word}")
}

pub fn clear_explain(n: usize) -> String {
    format!(
        "{} će biti uklonjeno iz reda za sve u sobi i muzika će stati. Ovo ne može da se poništi.",
        songs(n)
    )
}

pub fn members_title(n: usize) -> String {
    format!("{MEMBERS} · {n}")
}

pub fn reconnecting_in(secs: u64) -> String {
    format!("{RECONNECTING} za {secs} s…")
}

pub fn drift(ms: i64) -> String {
    format!("{ms:+} ms")
}

/// "Sinhronizovano · 4 ms" (low-latency mode shows the exact number).
pub fn synced_ms(ms: i64) -> String {
    format!("{SYNCED} · {} ms", ms.abs())
}

/// "+120 ms" / "0 ms" for the audio delay slider.
pub fn offset(ms: i64) -> String {
    if ms == 0 {
        "0 ms".into()
    } else {
        format!("{ms:+} ms")
    }
}

pub fn rtt(ms: u64) -> String {
    format!("ping {ms} ms")
}

pub fn queue_count(n: usize) -> String {
    format!("{QUEUE} ({n})")
}

// Links & MP3 downloads
pub const COPY_LINK: &str = "Kopiraj YouTube link";
pub const OPEN_YOUTUBE: &str = "Otvori na YouTube-u";
pub const DOWNLOAD_SONG: &str = "Skini kao MP3";
pub const DOWNLOAD_PLAYLIST: &str = "Skini celu plejlistu (MP3)";
pub const DOWNLOAD_ALL: &str = "Skini sve (MP3)";
pub const DOWNLOAD_QUEUE: &str = "Skini ceo red (MP3)";
pub const DOWNLOAD_CANCEL: &str = "Otkaži";
pub const DOWNLOAD_OPEN_FOLDER: &str = "Otvori folder";
pub const DOWNLOAD_PREP_FFMPEG: &str = "Preuzimam ffmpeg za MP3 (samo prvi put)…";
pub const DOWNLOAD_RESOLVING: &str = "Pripremam preuzimanje…";
pub const DOWNLOAD_CONVERTING: &str = "Pretvaram u MP3…";
pub const DOWNLOAD_QUEUED: &str = "Dodato na listu za preuzimanje.";
pub const DOWNLOAD_CANCELLED: &str = "Preuzimanje je otkazano.";
pub const DOWNLOAD_FAILED: &str = "Preuzimanje nije uspelo:";
pub const DOWNLOAD_FFMPEG_FALLBACK: &str =
    "ffmpeg nije dostupan — pesme se čuvaju u izvornom audio formatu.";

pub fn link_copied(url: &str) -> String {
    format!("Link kopiran: {url}")
}

pub fn copy_link_tooltip(url: &str) -> String {
    format!("{COPY_LINK}\n{url}")
}

pub fn download_single_done(title: &str) -> String {
    format!("Skinuto: {title}")
}

pub fn download_batch_done(downloaded: usize, skipped: usize, failed: usize) -> String {
    let mut parts = Vec::new();
    if downloaded > 0 {
        parts.push(format!("Skinuto: {}", songs(downloaded)));
    }
    if skipped > 0 {
        parts.push(format!("već na disku: {skipped}"));
    }
    if failed > 0 {
        parts.push(format!("nije uspelo: {failed}"));
    }
    if parts.is_empty() {
        "Nema pesama za preuzimanje.".into()
    } else {
        parts.join(" · ")
    }
}
