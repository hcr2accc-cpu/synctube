# SyncTube

Slušaj YouTube muziku zajedno sa ekipom, u isto vreme. Neko ubaci link (pesmu ili celu plejlistu) i svi čuju isto, u istom trenutku, svako na svojim zvučnicima i sa svojom jačinom zvuka.

*Listen to YouTube music in sync with friends. Developer docs (English): [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).*

## Preuzmi

| Sistem | Fajl |
|---|---|
| **Windows** | [synctube.exe](https://github.com/hcr2accc-cpu/synctube/releases/latest/download/synctube.exe): preuzmi i pokreni. |
| **Linux** (x86_64) | [synctube-linux-x86_64.tar.gz](https://github.com/hcr2accc-cpu/synctube/releases/latest/download/synctube-linux-x86_64.tar.gz): treba ti `mpv`, vidi [LINUX.md](LINUX.md). |
| **Android** | [synctube.apk](https://github.com/hcr2accc-cpu/synctube/releases/download/v0.8/synctube.apk) (verzija v0.8): pri instalaciji dozvoli instaliranje iz ovog izvora. |

Spisak svih verzija i šta je novo: [Releases](https://github.com/hcr2accc-cpu/synctube/releases).

## Kako da počneš

1. Preuzmi i pokreni SyncTube. Windows može da upozori da program nije potpisan: klikni **More info → Run anyway**.
2. Pri prvom pokretanju SyncTube sam preuzme ono što mu treba za zvuk (yt-dlp i mpv). To traje minut-dva, samo prvi put.
3. Klikni **Napredno** i nalepi **adresu servera** koju si dobio od onoga ko te zove. Upisuje se samo jednom, posle je SyncTube pamti.
4. Upiši **Sobu** (isto ime kao ostali), **Lozinku** ako soba ima lozinku, i svoj **Nadimak**.
5. Klikni **Poveži se**.

Ako piše „Budim server…“, sačekaj: server spava kad ga niko ne koristi, pa prvo povezivanje traje do minut.

## Kako da pozoveš prijatelje

Pošalji im tri stvari:

1. **Link za preuzimanje**: ovu stranicu (`https://github.com/hcr2accc-cpu/synctube`), ili direktno [synctube.exe](https://github.com/hcr2accc-cpu/synctube/releases/latest/download/synctube.exe) za Windows.
2. **Adresu servera** (počinje sa `wss://` i završava se sa `/ws`). Pošalji je **privatno**, porukom, a ne javno: ko ima adresu, može da uđe na server.
3. **Ime sobe** i **lozinku**, ako je imate.

Primer poruke:

> Skini SyncTube: https://github.com/hcr2accc-cpu/synctube/releases/latest/download/synctube.exe
> Pod „Napredno“ nalepi adresu servera: `wss://…/ws`
> Soba: `ekipa`, lozinka: `…`

Svi koji uđu u istu sobu slušaju isto. Kad izađe nova verzija, svako na ekranu za ulazak u sobu dobije dugme **Ažuriraj**, pa ne mora ništa ponovo da preuzima.

## Korišćenje

- **Dodavanje pesama**: nalepi YouTube link (pesma ili plejlista) i pritisni Enter ili **Dodaj**. Može i samo **Ctrl+V** bilo gde u prozoru.
- **Puštanje**: pusti, pauziraj (**razmak**) ili preskoči. Klikni ili prevuci traku napretka da premotaš.
- **Red pesama**: dupli klik pusti pesmu. Kad pređeš mišem preko pesme, možeš da je pomeriš, ukloniš ili staviš odmah posle trenutne. Polje za pretragu filtrira red.
- **Jačina zvuka** je samo tvoja, ne menja se drugima.
- **Nedavne sobe**: klikni na sobu sa liste da uđeš ponovo.

## YouTube prijava (opciono)

U podešavanjima (zupčanik), pod **YouTube nalog**, možeš da koristiš svoj YouTube nalog. Tada:

- puštaju ti se pesme sa ograničenjem godina (ako je nalog potvrđen kao 18+),
- sa YouTube Premium nalogom, pesme koje to imaju sviraju u boljem kvalitetu (256 kbps).

Prijava ostaje samo na tvom računaru i važi samo za tebe.

- **Firefox**: izaberi Firefox i prijavi se na youtube.com u njemu.
- **Brave / Chrome / Edge**: ovi browseri na Windows-u ne daju svoju prijavu drugim programima, pa se ona uvozi iz fajla:
  1. U browser dodaj dodatak „Get cookies.txt LOCALLY“ (Chrome Web Store).
  2. Na stranici `brave://extensions` (ili `chrome://extensions`, `edge://extensions`) kod tog dodatka klikni **Details** i uključi **Allow in Private**.
  3. Otvori privatni prozor (**Ctrl+Shift+N**), prijavi se na youtube.com, klikni na dodatak pa na **Export**.
  4. Zatvori privatni prozor i u SyncTube-u klikni **Uvezi iz Preuzimanja**. Posle toga obriši izvezeni fajl iz Preuzimanja.

Privatni prozor je važan: YouTube menja prijavu dok je browser otvoren, pa prijava izvezena iz običnog prozora brzo prestane da važi. Uvezena prijava obično traje nedeljama. Kad istekne, ostale pesme i dalje rade, a ti samo ponovi korake 3 i 4. **Proveri prijavu** kaže da li prijava radi.

## Česti problemi

- **Pesma ne može da se pusti**: SyncTube je preskoči i javi. Najčešće je to pesma sa ograničenjem godina (vidi YouTube prijavu) ili pesma koja nije dostupna u našoj zemlji.
- **Odjednom ne radi nijedna pesma**: YouTube se ponekad promeni. SyncTube pri svakom pokretanju sam ažurira yt-dlp, pa pomaže da ga ugasiš i ponovo upališ (ponekad tek sutradan, kad izađe ispravka).
- **„Server nije dostupan“**: proveri da li je adresa servera tačno nalepljena, sa `wss://` na početku i `/ws` na kraju.
- **Red pesama je nestao**: server se povremeno restartuje i tada zaboravi red. Svi se sami ponovo povežu, samo ponovo dodajte pesme.

Podešavanja i log su u `%APPDATA%\SyncTube\` (Windows) ili `~/.config/synctube/` (Linux). Ako nešto ne radi, pošalji `synctube.log` iz te fascikle onome ko održava SyncTube.
