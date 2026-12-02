# ReadAlong

An Android e-reader with an optional audiobook mode that highlights each word as it
is spoken, the way karaoke lyrics are highlighted.

## What it does

- **Library** — import books with the system file picker (or "Open with" from a file
  manager), see covers, word counts, formats and how far you are in each book.
  Long-press a book to remove it.
- **Reading** — reflowable, scrollable chapters with serif/sans typefaces, text
  size, line spacing, four page themes (Paper, Sepia, Night, Slate), a table of
  contents, and per-book resume position.
- **Audiobook mode** — reads one sentence at a time and paints the current word
  behind the text. Play/pause, skip a sentence, change speed (0.5×–2.5×), pick a
  voice, and tap any sentence to start reading from there. Playback continues into
  the next chapter automatically.
- **Follow along** — while the audiobook reads, the view scrolls so the sentence
  being spoken stays in the middle of the screen. Dragging the page by hand takes
  over for ten seconds and then following resumes; turn it off completely with
  "Follow the reading" under Reading appearance (or in Settings).
- **Background playback** — playback keeps going when you leave the reader or
  switch apps. A media notification shows the book and chapter with previous /
  play / next / stop, and the same controls appear on the lock screen, the media
  output switcher and Bluetooth headsets. Opening the book again reattaches to the
  running session with its word highlight where it left off.
- **Sleep timer** — the moon button in the reader's top bar stops playback after 5,
  10, 15, 30, 45 or 60 minutes, with the remaining time ticking in the play bar.
  The timer lives in the reading session, so it still fires after you lock the
  phone or leave the app.
- **On-device voices** — two backends:
  - the Android system text-to-speech engine and its installed voices, or
  - downloadable MediaPipe neural voices (Phonon 31M, PocketTTS 100M) that run
    entirely on the phone. The catalog mirrors FreeChat's
    `com.freechat.app.speech.SpeechModelCatalog`.

## Supported formats

| Format | How text is extracted |
| --- | --- |
| EPUB 2/3 | OPF spine order, XHTML blocks, NCX or EPUB 3 nav titles, cover image |
| MOBI | PalmDOC LZ77 or HUFF/CDIC text records, EXTH title/author, embedded cover |
| PDF | PDFBox text layer, one chapter per page, first page rendered as cover |
| DOCX | `word/document.xml` paragraphs and heading styles, core properties, thumbnail |
| ODT | `content.xml` paragraphs/headings, metadata, thumbnail |
| FB2 | FictionBook sections, embedded base64 cover |
| RTF | control-word stripping with `\'hh` and `\uN` decoding |
| HTML/XHTML | DOM block extraction with heading levels |
| Markdown | headings become chapters, inline markers stripped |
| TXT | chapter-heading detection, otherwise paragraph-aligned chunks |

DRM-protected books, image-only PDFs (no text layer), password-protected PDFs, and
Amazon's Print Replica MOBI files are rejected with a message rather than opened
blank.

## How karaoke highlighting works

`SpeechScript` (in `tts/SpeechScript.kt`) indexes a chapter into sentences and words
with character offsets into the **same** text the reader renders. Sentences are kept
under ~280 characters so highlighting reacts quickly and pause/resume is cheap.

- System engine: `UtteranceProgressListener.onRangeStart` supplies exact character
  ranges. Engines that do not report ranges fall back to a word-length timer.
- Neural engine: MediaPipe `AudioChunk.wordTimestamps` supplies ranges per chunk; a
  duration estimate is used when a chunk has none.

`AudiobookPlayer` speaks the current sentence, publishes the word range, advances on
completion, and asks `ReaderController` to open the next chapter at the end.
Each paragraph reports where the spoken sentence starts in its text layout, which
is how the reader centres that line instead of the whole paragraph (long
paragraphs would otherwise never scroll). A drag or fling freezes that centring
for ten seconds so reading ahead is not fought by the follow scroll.

## Project layout

```
app/src/main/java/com/readalong/app/
  data/       Book models, private-storage library, DataStore settings/progress
  format/     Format detection and one parser per format
  tts/        Speech script, system + neural engines, model downloader, player
  playback/   Live session registry and the foreground media service
  ui/         Library, reader (word highlight, TOC, sheets), settings, theme
```

Books and extracted chapters stay in app-private storage:
`<files>/library/<id>.<ext>`, `<id>.json`, `<id>.cover.jpg`. Neural models live in
`<files>/speech/tts/`.

## Build

Requires JDK 21 and Android SDK 35. The SDK path is in `local.properties`.

```bash
cd androidApps/ReadAlong
sh gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The APK is arm64-v8a only, matching the other phone apps in this repository. The
debug APK is large because MediaPipe and the extended icon set are not shrunk; a
release build with R8 enabled would be much smaller.

## Tests

`app/src/test/java/com/readalong/app/` covers:

- sentence splitting, abbreviations, decimals, long-sentence chunking and word
  offset mapping (`SpeechScriptTest`),
- plain text chapter detection, Markdown/HTML headings, EPUB metadata/spine/TOC/
  cover, MOBI PalmDOC and HUFF/CDIC text with EXTH metadata and cover, DOCX
  headings and core properties, RTF escapes, and text normalization (`ParserTest`).

## Background playback

`PlaybackRegistry` holds the one reader session that is allowed to speak outside
the reader. `ReaderController` registers itself and, as soon as speech really
starts, starts `PlaybackService`, which promotes itself to a `mediaPlayback`
foreground service, posts a `MediaStyle` notification and hosts a framework
`MediaSession` for the lock screen and headset buttons. A partial wake lock keeps
text-to-speech running with the screen off.

Leaving the reader while playing only detaches the UI; returning to the same book
picks the live session up again. Closing the reader while paused, or pressing the
notification's Stop, releases the voice and removes the notification. Only one
book can play at a time — opening another one stops the previous session. The
notification needs the Android 13+ notification permission, which the app asks
for the first time a book is opened.

The sleep timer is a wall-clock deadline in `ReaderController`, so it survives the
reader screen closing and fires while `PlaybackService` keeps the process alive.
During its last 30 seconds the voice fades out, so the pause does not cut a
sentence off mid-word; cancelling the timer or letting the next one start puts the
volume back. When it elapses it pauses playback (rather than releasing the
voice), saves the position and leaves the notification paused, so the book
resumes where you fell asleep.

The neural voices fade smoothly because their `AudioTrack` gain is adjustable
while speaking. The system voice takes gain per utterance, so there the fade
steps down at each new sentence.

## Limitations

- The notification reports sentence progress rather than elapsed audio time, so
  the system media player's seek bar stays at 0:00 and its timeline cannot be
  scrubbed; skipping a sentence is the seek control.
- Resume position is stored per sentence; reopening a book scrolls to that sentence
  but does not preserve an exact pixel offset.
- System TTS word ranges depend on the installed engine; without them the highlight
  is timed rather than sample-accurate.
- EPUB images, tables' layouts, footnotes and CSS styling are not rendered; text is
  reflowed by the reader.
