# AsafNuvio (phone and iPhone): rules for Claude

This repo is AsafNuvio for Android phones and iPhone (Kotlin Multiplatform; Android id `il.asafnuvio.mobile`). It is
a fork of NuvioMobile-Enhanced (luqmanfadlli/NuvioMobile-Enhanced), which takes official Nuvio Mobile
(NuvioMedia/NuvioMobile). It is public: never write anything private here.

## Talking to Asaf

- He writes in Hebrew; always answer in English.
- Texts he will send to his users are in Hebrew and say "I" (הוספתי), never "we".
- Release notes and Telegram posts: no line starts with English letters, few English words.

## Branches and upstreams

- Base branch: `asafnuvio`. Work on a feature branch, merge into `asafnuvio` with `--no-ff`.
- Enhanced (`enhanced`): merged whole. Official Nuvio Mobile (`cmp-rewrite`): Enhanced merges it in batches; between
  those, cherry-pick (`-x`) official fix/perf commits that apply cleanly, and leave conflicting ones for Enhanced.
- `claude/auto-*` branches come from the daily cloud check (07:00 Israel). Each push gets an Android test build and
  a Telegram message to Asaf. That check never pushes to `asafnuvio` and never releases.

## What is ours (keep it through every merge)

- Every line or block marked with an `AsafNuvio` comment.
- Branding: our splash logos (`ic_splash_logo*.webp`) and our AsafNuvio intro. In `AppGate.kt`, `playLaunchIntro`
  stays `remember { false }`: Enhanced's animated Nuvio logo is not played.
- `.github/workflows/asafnuvio-*.yml` are ours. The build writes `local.properties` there in both the android and
  ios jobs (including `INTRODB_API_URL`; empty values in such lines silently switch features off).
- Do not bulk-translate the app.

## Our features (AsafNuvio only; keep them working through every merge)

- Identity: name "AsafNuvio", our icons, splash and intro; the AsafNuvio theme (the site's blue to purple) is free,
  the default when none is chosen, set once per profile, and never uploaded to the account (the official app reads
  it). The in-app updater reads our releases (asaf27064/AsafNuvioMobile).
- Free build for guests: without an account the app takes the site's free build.
- Subtitles from the site: the match percentage as a badge, a tapped AI row is taken at once (the site is told about
  the tap first), the AI translation's progress, and which subtitle was chosen at an episode's start.
- Telegram (`features/telegram`, `features/asafnuvio`): the viewer's own Telegram account, per profile and this device
  only (never uploaded to the account); sources found in their chats, groups and channels by the title's names, with
  a picker for which groups and channels to search; live broadcasts; offered once per profile and shown on the main
  page. Only in builds that carry it.
- Skip intro/recap/credits for series through IntroDB (`INTRODB_API_URL` in both build jobs).
- More on Telegram: `ASAFNUVIO-TELEGRAM.md`.

## Never

- Never mention, credit or link other Hebrew Kodi/Nuvio builds or their Telegram channels in code, comments or
  commits.
- Never print a stream URL path: debrid and add-on URLs carry the user's key. Host names only.
- Never commit secrets; never read or paste them. Never take another app's keys or IDs.
- Never change a default or a behavior Asaf has not approved; nothing opens to the public without his own yes.
- Never post to the Telegram channel without showing Asaf the exact text and getting his approval first.
- Changes must not affect users who do not use the feature.

## Building and releasing

- Only through GitHub Actions: `gh workflow run asafnuvio-build.yml --ref <branch> -f release=false|true`. Jobs:
  version, android, ios (macos-26), release. `release=true` publishes `v1.1.0-an.N`, which the in-app updater reads.
- The ios job is often cancelled for lack of macOS capacity; the release job still runs. The site links
  `releases/latest/download/AsafNuvio.ipa`, so a release without its own IPA must get the latest good
  `AsafNuvio.ipa` uploaded to it (`gh release upload <tag> AsafNuvio.ipa --clobber`) until the ios job can be rerun.
- Release notes: Hebrew, one "• item" per line (the phone shows plain text), then
  `gh release edit <tag> --notes-file <file>`.
- Poll GitHub sparingly (long sleeps, few calls); heavy polling hits the API rate limit.
- The emulator exists only on Asaf's computer; a cloud session relies on the CI build and leaves the emulator check
  for later.

## Commits

- Say what changed and why, plainly; name Asaf's report when a change comes from one.
- End every commit message with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Features built in the TV app (asaf27064/AsafNuvioTV) belong here too where they fit, and the other way round.
