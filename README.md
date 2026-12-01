# 🎵 MusiCal — Lettore Musicale Nativo per Android 16

![Versione](https://img.shields.io/badge/versione-0.2.16-8B5CF6)
![Android](https://img.shields.io/badge/Android-16%20(API%2036)-7C3AED)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.0-A855F7)
![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20Material%203-C084FC)
![Media3](https://img.shields.io/badge/Audio-AndroidX%20Media3%20(ExoPlayer)-6D28D9)
![Test](https://img.shields.io/badge/test-398%20passed-success)

**MusiCal** è un lettore musicale locale veloce, curato e privo di pubblicità o tracciamento, sviluppato nativamente per **Android 16 (API 36)** in **Kotlin** e **Jetpack Compose**.

Unisce un motore audio **AndroidX Media3 (ExoPlayer)** ad alte prestazioni a un design **Obsidian & Electric Violet** (con Tema Chiaro anti-glare ed Edge-to-Edge nativo), offrendo coda intelligente, layout personalizzabili, **Smart Auto-Tagger** con testi Karaoke, profili artista verificati, scrobbling **Last.fm** e backup locale completo.

---

## ✨ Funzionalità Principali

### 🎧 Player a Doppio Livello & Riproduzione in Background
- **Mini-Player Fluttuante**: barra a pillola condivisa in tutta l'app (incluso il Profilo Artista) con seekbar superiore espandibile, badge del minutaggio sopra il dito, swipe orizzontale per cambiare brano e pulsante rapido `+`.
- **Player a Schermo Intero**: sfondo dinamico estratto dalla copertina (*AndroidX Palette*), carosello copertine fluido, intestazione contestuale cliccabile per saltare ad Album/Playlist/Artista, card artista dedicata e ripristino automatico in pausa dell'ultima sessione all'avvio.
- **Background Resiliente**: Foreground Service proattivo con controlli su lock screen, gestione automatica dell'Audio Focus e guida integrata nelle Impostazioni per sbloccare le restrizioni batteria OEM.

### 📋 Coda Intelligente & Riproduzione Automatica
- **Doppia Coda Separata**: distinzione netta tra **Coda Utente** prioritaria e **Riproduzione Automatica** (finestra continua di 15 brani rigenerabile al volo con un tocco).
- **Controllo Totale**: sincronizzazione 1:1 con *Shuffle* e *Ripeti*, riordinamento Drag & Drop, pulsante `↑` per portare un brano in cima e gesto **Swipe-to-Queue** rapido su qualsiasi lista.

### 🗂️ Libreria Multi-Sorgente, Griglie & Ricerca Globale
- **Scansione Intelligente**: esclude automaticamente note vocali, suonerie e registrazioni OEM tramite i flag nativi di Android 16 ed euristiche sul percorso; in alternativa supporta *Cartella Music*, *Tutto* o *Cartelle a scelta* (SAF), con avvio istantaneo (<15ms).
- **Layout Indipendenti**: viste **Elenco** o **Griglia (`2×2`, `3×3`, `4×4`)** selezionabili separatamente per *Brani*, *Album* e *Playlist*, 4 ordinamenti invertibili, **Fast Scroller** a 60/120fps con bolla alfabetica (`#`, `A-Z` / `Z-A`) e tasto rapido *"Torna in alto"*.
- **Ricerca Globale con Filtri**: risultati uniformati e scorrevoli su 5 filtri (*Tutto*, *Brani*, *Artista*, *Album*, *Playlist*) con gestione intelligente del tasto Indietro per chiudere prima la tastiera.
- **Raggruppamento Avanzato & Brani Inediti**: gestione accurata di artisti con virgola nel nome (es. *Tyler, The Creator*), album realmente intitolati *"Sconosciuto"* e creazione automatica dell'album **"Unreleased"** per singolo artista (con scansione batch nelle Impostazioni).

### 🏷️ Smart Auto-Tagger & Testi Karaoke
- **Metadati & Copertine HD**: arricchimento tramite **Deezer** e **LRCLIB** (copertine 1000×1000px, riconoscimento `Artista - Canzone`, unificazione dell'`Album Artist`), scrittura fisica in Unicode (`UTF-16`/`UTF-8`) su Scoped Storage e archivio copertine locale persistente.
- **Editing Singolo e Batch**: anteprima *"Prima vs Dopo"*, Quick-Edit, unificazione o separazione di album misti e modifica del singolo brano direttamente dalla schermata dell'album.
- **Karaoke & Testi con un Tocco**: vista testi sincronizzati (`.lrc`) centrata con auto-scroll fluido, tap-to-seek, regolazione offset, blocco di chiusure accidentali durante lo scroll e **download automatico del solo testo** toccando l'icona Testi nel player senza alterare gli altri tag.

### 👤 Profili Artista & Gestione Duplicati
- **Scheda Artista Istantanea**: apertura immediata con foto HD da Deezer e biografie verificate anti-omonimia da **Last.fm** e **Wikipedia**, separazione dei progetti in collaborazione, lista brani espandibile con effetto *peek* ed editor manuale di foto e biografia.
- **Pulizia Duplicati**: rilevamento dei doppioni negli album con confronto tecnico (bitrate, sample rate, percorso), ascolto in anteprima, eliminazione sicura o opzione *"Ignora duplicati"*.

### 💜 Playlist, Effetti Audio, Last.fm & Backup
- **Playlist Curate**: riordinamento manuale Drag & Drop, copertine personalizzate con **ritaglio 1:1 interattivo** e zoom con sfondo sfocato, più playlist permanente *"Brani preferiti"* fissata al primo posto.
- **Audio DSP, Timer & Statistiche**: **Equalizzatore a 5 bande** con preset, **Bass Boost ibrido** (efficace anche sugli speaker del telefono) e Virtualizer 3D; **Sleep Timer** con dissolvenza volume; **Statistiche d'ascolto** basate sul raggiungimento del 50% di ascolto effettivo.
- **Last.fm Scrobbler**: login nativo protetto da *AndroidKeyStore*, supporto avatar GIF animate, chiavi API modificabili in-app e coda offline su database Room con sincronizzazione automatica.
- **Backup, Lingua & Aggiornamenti**: esportazione/ripristino locale JSON (incluse copertine playlist, preferiti e statistiche), cambio lingua istantaneo (*Italiano* / *English*) senza riavvio e verifica release GitHub con note bilingue in Markdown.

---

## 🛠️ Stack Tecnologico & Struttura

| Ambito | Tecnologie |
| :--- | :--- |
| **Target OS** | **Android 16** (`compileSdk = 36`, `minSdk = 36`, `targetSdk = 36`) |
| **Linguaggio & Build** | Kotlin `2.1.0`, Java `21`, AGP `8.8.0`, KSP `2.1.0-1.0.29`, Gradle `8.11.1` |
| **UI & Grafica** | Jetpack Compose (BOM `2025.01.00`), Material 3, AndroidX Palette, Coil `2.7.0` |
| **Audio & Tagging** | AndroidX Media3 `1.5.1` (`ExoPlayer`, `MediaSessionService`), `jaudiotagger` `2.2.3` |
| **Dati & Rete** | `AtomicFile` JSON, Room `2.6.1`, SAF, OkHttp `4.12.0` (Deezer, LRCLIB, Last.fm, Wikipedia, GitHub) |
| **Qualità** | JUnit 4 + Mockito (**398 unit test** su JVM), R8 / ProGuard attivo in release |

```text
app/src/main/java/com/example/musicplayer/
├── MainActivity.kt          # Single-Activity Edge-to-Edge, tema e lingua in-place
├── data/                    # Repository, cache Instant-On, modelli, Tagger, Last.fm, Backup e Update
├── playback/                # PlaybackService (ExoPlayer), QueueCoordinator, Equalizer, SleepTimer
└── ui/                      # MainScreen, MusicViewModel, componenti Compose, Auto-Tagger e Tema
```

---

## 📲 Download APK

Per installare subito **MusiCal v0.2.16** su un dispositivo con **Android 16**, scarica l'APK dalla pagina [**Releases**](https://github.com/PublicGiu/MusiCal/releases/tag/v0.2.16):

👉 **[Scarica MusiCal-v0.2.16.apk](https://github.com/PublicGiu/MusiCal/releases/download/v0.2.16/MusiCal-v0.2.16.apk)**

---

## 🚀 Compilazione dai Sorgenti & Chiavi API

### Prerequisiti
- **Android Studio** con **Android 16 SDK (API 36)** e **JDK 21**.

### Setup Rapido
1. Clona il repository e crea il file `local.properties` a partire dal template [`local.properties.example`](local.properties.example):
   ```bash
   git clone https://github.com/PublicGiu/MusiCal.git
   cd MusiCal
   cp local.properties.example local.properties
   ```
2. Imposta `sdk.dir` in `local.properties`. Le chiavi Last.fm (`lastfm.apiKey` e `lastfm.sharedSecret`) sono **opzionali** e possono anche essere inserite direttamente dall'app in **Impostazioni → Last.fm Scrobbler** (cifrate con *AndroidKeyStore* ed escluse dai backup).
3. Compila o esegui i test:
   ```powershell
   # APK Debug
   .\gradlew.bat assembleDebug

   # APK Release ottimizzato (R8) senza chiavi embedded
   .\gradlew.bat assembleRelease -PexcludeLastFmKeys=true

   # Suite di Unit Test (398 test su JVM)
   .\gradlew.bat testDebugUnitTest
   ```
