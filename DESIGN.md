# Hear Design Guide (`DESIGN.md`)

Design rules for all Hear (`app.hear.music`) Android screens.

## Rule #1: One Action, One Control
**Never put multiple buttons or text elements for the same use case on one screen.**
- Before shipping any screen, list every user action and confirm each appears **exactly once**.
  - Example (forbidden): top-right **Later** / **Not now** / **Hide** pill *plus* bottom **Maybe later** / **Continue in background** button.
  - Example (correct): keep one clear dismiss button at the bottom; let Android's Back button serve as the gesture shortcut.
- Secondary actions must do something genuinely distinct (for example, **Maybe later** snoozes for this session or 14 days, while **Skip this version** / **Don't ask again** persists permanently).
- Avoid repeating the same status text in both a badge, a subtitle, and a banner on the same screen.

## Brand & Color
- **Primary accent:** Hear red `#FF3B30` (subtle tint `#FF3B30` at 14% alpha, border 35% alpha, light label `#FF6961`).
- **Background default:** **Soft color** (`aeriSpec.pages` and `aeriSpec.player` = `BackdropKind.Fade`), keeping `Look.background = LookBackground.Theme` so Material You and Liquid Glass continue to work.
- **Full-screen dark surfaces:** Match the exact rendered corner pixel of any embedded video (`#0A0A0A` for `hear_get_started.mp4`, `#0B0B08` for `hear_share_graph.mp4`, `#0C0C0C` for `hear_update.mp4`) — verify by sampling a real-device screenshot so no seam appears.
- **Secondary controls:** `Color.White.copy(alpha = 0.09f–0.10f)`.
- **Text hierarchy:** `#FFFFFF` primary, `#B4B4BC` body, `#7A7A84` quiet tertiary link.

## Full-Screen Video & Motion
- **Hybrid rule:** Use optimized silent H.264 MP4s (`-an -movflags +faststart`, ≤ 800 KB) for rich brand moments (`hear_get_started`, `hear_share_graph`, `hear_update`, `hear_offline`, `hear_reconnect`). Bind **real-time state** (download progress bars, `%`, byte counts) in Compose code — never bake fake progress into video.
- **Seamless framing:** Full edge-to-edge width (`fillMaxWidth().aspectRatio(1f)` for square clips) inside `Modifier.weight(1f)`, with soft vertical gradient edge fades matching the exact video corner hex.
- **Meaningful per-state animations:** Follow one continuous **Hear logo + 3.5mm audio jack + white cable-tie tag** story (inspired by `hear_update_full.mp4`, **no `"1"` badge** and **version alone on the tag — never `%`**):
  - `Available`: muted logo with hovering jack carrying the white `X.Y.Z` tag; snaps upward into the logo when **Update now** is tapped.
  - `Downloading`: plugged-in jack with pulsing red/gray equalizer waveform, upward data dots, white `X.Y.Z` tag, and logo filling smoothly bottom-to-top from real `done / total`.
  - `Ready`: jack unplugs downward, logo pops vibrant red + white with diagonal shine sweep, twin soundwave arcs from both ear cups, and subtle sparkle ring burst.
  - `Installing`: rotating dual-arc spinner around the Hear vector logo.
  - `Failed`: wire snaps cleanly **once** in the middle with a resting tilted white `FAILED` tag and muted gray logo (no repeated shaking).
  - `Maybe later`: gray headphones morph into a solid **white Settings gear** with the **red ear inside**, and the red cable winds tightly twice around it with the white version tag resting upper-right (no `"1"` badge).
- **Lifecycle:** Always pause `MediaPlayer` on `ON_PAUSE`, resume on `ON_RESUME` (only if looping), and release on dispose. Strip audio tracks (`-an`) and mute (`setVolume(0f, 0f)`) so music playback is never interrupted.

## Layout & Typography
- **Buttons:** Rounded pill (`RoundedCornerShape(50)`).
  - Primary CTA: `56.dp` height, `#FF3B30`, white bold `16.sp`.
  - Secondary CTA: `48.dp` height (or `52.dp` when sole pill), translucent white, `15.sp` SemiBold.
  - Tertiary permanent action: plain text link, `12.5–13.sp`, `#7A7A84`, generous tap padding.
- **Headlines:** `27–30.sp` ExtraBold, centered, tight line-height (`32–35.sp`).
- **Body copy:** American English, short and human (`14.5–15.sp`, `21–22.sp` line-height).
- **Safe areas:** Respect `statusBarsPadding()` and `navigationBarsPadding()` on every full-screen overlay; use `.blockPointers()` so taps never leak to Home underneath.

## Real-Device Visual Verification
- Preview every new or modified full-screen view on **`Hear Dev`** (`app.hear.music.dev`) via `scripts/preview-screen.ps1` and inspect the captured PNGs before committing:
  - Check for **zero duplicate buttons/text** (Rule #1).
  - Check video corner pixels match the screen background with **zero visible seam**.
  - Check spacing, typography, status-bar clearance, and `logcat` errors.
