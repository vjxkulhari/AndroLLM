# Changelog

## [1.2.1] - 2026-12-18

### Create images in Chat

- Ask in English, Hindi or Hinglish, or type `/image` followed by a description. Try “एक पोस्टर बनाओ”.
- Choose an image model from your enabled OpenAI, OpenRouter or Gemini providers. Review the provider before tapping **Generate**. Only the current prompt is sent for generation.
- View the result in the conversation, save it to a location you choose, or regenerate it. You can cancel an in-progress request.

### Privacy and cost controls

- Incognito images stay in memory unless you explicitly save a copy. Regular chat images are stored with their conversation.
- Provider access, pricing and rate limits apply. Free Only and hard spending caps restrict generation to verified free options when paid costs cannot be bounded.

### Fixes

- AI Horde connection failures now show an error instead of crashing Chat. Temporary connection failures and timeouts no longer automatically disable the model.

## [1.2.0] - 2026-12-17

- Choose Balanced, Aggressive, Custom or Off in **Settings → Smart Auto Mode → Token Optimization**.
- Tap the usage indicator after a Smart Auto reply to see token counts, estimated savings and response speed.
- Keep recent conversation turns within a configurable budget. Older messages can be condensed into short excerpts without extra API calls.
- Improve local GGUF context handling and KV cache reuse.
- Fix a startup crash and keep privacy switches inside the settings card on narrow screens.

## [1.0.8] - 2026-12-12

### User Interface
- Refined Liquid Glass design across Light and Dark themes (warm neutral Light Mode, charcoal + muted purple Dark Mode).
- Redesigned Chat top navigation into three independent floating Liquid Glass buttons (History, Online/Offline Mode switcher, New Chat `+`).
- Added ChatGPT-style smooth top gradient fade underneath the floating top navigation so messages scroll and fade naturally.
- Switched to edge-to-edge system bar rendering with contrast-aware status bar and navigation bar icons.
- Added purple user message bubbles (`#673AB7`, white text, `20dp` rounded corners, `85%` max width) and darker purple Send button.
- Compacted the floating bottom navigation bar and chat input composer to maximize available conversation space.
- Center-aligned the empty-state description.

### Launcher Icon
- Updated Light and Dark Mode launcher icon assets with `16%` adaptive icon inset so the full `A` logo and purple sparkle fit cleanly within launcher masks.
- Implemented `<activity-alias>`-based system-theme launcher icon switching (`MainActivityLight` / `MainActivityDark`) independent of AndroLLM's internal theme.

### Bug Fixes & Stability
- Fixed floating top navigation placement so it stays anchored at the top of the screen above the conversation area.
- Removed duplicate `ModalNavigationDrawer` from Playground (`HomeScreen`) that bled into `ChatScreen` during horizontal transitions.
- Fixed safe-area insets across all five main screens (`Chat`, `Playground`, `Providers`, `Analytics`, `Settings`).
