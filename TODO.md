This is a list of things left to do, each bullet point is a feature. I want them developed in their own commits. Make sure you use the ponytail skill if it isn't active already, if you don't have that abide by YAGNI. Make sure to keep the decision log up to date as you work through items. Look at the DECISION_LOG.md to figure out what has already been done. Compact the decision log if it starts to get too large (500+ lines). Look at ARCHITECTURE.md for where to get started with each feature. Never remove my section headers as this is an always evolving file. If an active TODO needs user input before getting started, move that todo to the bottom of the active TODOs and write the questions under "Need user input". When coding use CODING_STYLE.md a a reference. Spin off agents if you can accomplish things with a cheaper model, or need to perserve context. search before creating anything new. run the focused test, not the full suite. never re-run a test that just passed. state the plan before editing more than one file. Don't read full outputs from commands, instead pipe them and extract what you need. Before working on an item, create a test that fails if you can, the feature will be good when it is green. If you were able to test, we don't need a manual confirmation step, and we don't need to add it there.

Workflow for this file (agents: follow it exactly, it prevents lost work):

1. Remove any successful confirmations.
2. Look at Active TODOs and Failed confirmations. If two are likely related, group them together under failed confirmations with the active TODO being a child of the Failure.
3. Start working one item at a time Starting with "Failed confirmations", then moving onto "Active TODOs". As items are completed, include a change to TODO.md showing where we currently are with the work in the DECISION_LOG.md. Ensure that once a task is completed it is added to DECISION_LOG.md, and the bullet in TODO.md is moved to Manual Confirmation with its `(DECISION_LOG N, commit hash)` reference.
4. When a failed confirmation is reworked, it should be moved back into Manual Confirmation.

## Need user input

- Larger free TTS models (parked TODO): which direction? (a) quality-first on-device neural voice ~80-100M params (e.g. Kokoro-82M) — needs ONNX/runtime work and a ~300-400MB download; (b) more Piper/VITS-style voices via the existing MediaPipe path — cheap to add, modest quality; (c) cloud-quality "free" models (Orpheus-3B class) — too large for phones as-is. Also: how much per-voice download size is acceptable, and must it stay fully offline?
- AI/neural voice highlighting: the MediaPipe neural engine cannot report word timings, so the current fallback paints a guessed word on a timer. Confirm the desired behaviour — sentence-level highlight only (recommended), or keep the guessed word highlight and accept drift? The random-letter bug is being fixed regardless.

## Active TODOs

- We should add support for much larger free TTS models that sound really good and have good pacing. Are there any better ones (parked — see Need user input)

## Manual Confirmation

- Add a preview in settings for what the theme changes will look like. (DECISION_LOG 5, 4bfda50) — build green; needs a visual check of the miniature page on all four themes and at large text sizes.
- The karaoke feature is highlighting random individual letters. Also it doesn't seem to be following allong with the ai voice, just the normal TTS. (DECISION_LOG 2, 5b72616) — unit tests green; needs an on-device listen: system voice should highlight whole words, neural voice should highlight the sentence only.
- The voice picker should follow the theme of the app — done with: The voice picker should play a sample when it is clicked. (DECISION_LOG 3, 94d4b05) — needs a visual/audio check in the reader sheet and in Settings.
- When scrolling, if audio isn't playing, the sentence should be changed as the user scrolls (incase they are reading themselves). We should keep their place this way. (DECISION_LOG 4, ab6ad3e) — unit tests green; needs an on-device scroll-then-reopen check.

## Successful confirmation (keep this secton, but remove items as they are added to the decision log)

- 

## Failed confirmation

- 

## Later

- 

## Test later

- 

## Possible re-evaluations.

- 
