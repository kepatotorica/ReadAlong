This is a list of things left to do, each bullet point is a feature. I want them developed in their own commits. Make sure you use the ponytail skill if it isn't active already, if you don't have that abide by YAGNI. Make sure to keep the decision log up to date as you work through items. Look at the DECISION_LOG.md to figure out what has already been done. Compact the decision log if it starts to get too large (500+ lines). Look at ARCHITECTURE.md for where to get started with each feature. Never remove my section headers as this is an always evolving file. If an active TODO needs user input before getting started, move that todo to the bottom of the active TODOs and write the questions under "Need user input". When coding use CODING_STYLE.md a a reference. Spin off agents if you can accomplish things with a cheaper model, or need to perserve context. search before creating anything new. run the focused test, not the full suite. never re-run a test that just passed. state the plan before editing more than one file. Don't read full outputs from commands, instead pipe them and extract what you need. Before working on an item, create a test that fails if you can, the feature will be good when it is green. If you were able to test, we don't need a manual confirmation step, and we don't need to add it there.

Workflow for this file (agents: follow it exactly, it prevents lost work):

1. Remove any successful confirmations.
2. Look at Active TODOs and Failed confirmations. If two are likely related, group them together under failed confirmations with the active TODO being a child of the Failure.
3. Start working one item at a time Starting with "Failed confirmations", then moving onto "Active TODOs". As items are completed, include a change to TODO.md showing where we currently are with the work in the DECISION_LOG.md. Ensure that once a task is completed it is added to DECISION_LOG.md, and the bullet in TODO.md is moved to Manual Confirmation with its `(DECISION_LOG N, commit hash)` reference.
4. When a failed confirmation is reworked, it should be moved back into Manual Confirmation.

## Need user input

- 

## Active TODOs

- The karaoke feature is highlighting random individual letters. Also it doesn't seem to be following allong with the ai voice, just the normal TTS. Is that expected? If so when using the ai voice we should probably only show the sentence being read as highlighted.
- The voice picker should follow the theme of the app
- The voice picker should play a sample when it is clicked.
- We should add support for much larger free TTS models that sound really good and have good pacing. Are there any better ones
- Add a preview in settings for what the theme changes will look like.
- When scrolling, if audio isn't playing, the sentence should be changed as the user scrolls (incase they are reading themselves). We should keep their place this way.

## Manual Confirmation

- 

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
