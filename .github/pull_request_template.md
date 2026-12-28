<!--
Title: what changes for someone using the app, with the area first if it helps.
  Good: "Widgets: Next and Previous point the right way in right-to-left languages"
  Not:  "Fix MiniPlayer.kt" / "Update playback"

One PR, one change. Lines inside these comment marks don't show up; delete any section that doesn't apply.
-->

<!-- 1. What was wrong or missing, and what the app does now, in a sentence or three. Write it for a listener, not for the code. Link the issue if there is one: "Fixes #12" if this fixes all of it, "Refs #34" if it's one part. -->

### Kind

<!-- Check one box. -->

- [ ] Fix: something was broken and now works as intended
- [ ] New or changed: a feature, or a change to how something looks or works

### Changes

<!-- What you changed and where, one bullet per change, with the file or function. Say why wherever the code alone doesn't.

- **The mini player's wave no longer travels** (`app/src/main/kotlin/io/github/grapedjuice/ytmrs/ui/MiniPlayer.kt`). In the Material You look it had every page drawn 60 times a second while music played; now it is drawn again only as the song goes on.
-->

-

### Checked

<!-- Say what you checked and what happened. If the change affects the app, say what you tapped or played. For a bug, say how you reproduced it. For a speed, memory or battery claim, give the numbers before and after.
The release build matters because shrinking can break things the tests don't see. Both checks also run on the PR itself. -->

- [ ] `./gradlew :innertube:test :jam:test :link:test :cast:test testDebugUnitTest lintDebug`
- [ ] `./gradlew assembleRelease`
- Phone and Android version: <!-- Pixel 9, Android 16. Add the maker's Android skin and its version if it has one, and say if it was an emulator. -->
- Account: <!-- signed out / signed in without Premium / signed in with Premium. Playback, library and likes behave differently for each. -->
- Look: <!-- Aeri / Material You / Liquid Glass. For anything you can see; add light or dark if it matters. -->
- Played on: <!-- phone / Bluetooth / Chromecast, DLNA or FCast / Android Auto / a computer over Aeri Link. Only if the change affects playback. -->
- What I tried:

### Screenshots

<!-- For anything you can see: before and after, or a short screen recording for motion and gestures. Hide your account name and picture if they show. Delete this section otherwise. -->

### Not covered

<!-- Anything a reviewer might expect that this PR leaves out: phones, Android versions or looks you couldn't test, known limits, costs (battery, mobile data, memory, APK size), a new permission or a new service the app connects to, follow-ups. Delete if there's nothing. -->
