# Third-party assets bundled in app/src/main/assets

## KaTeX
- Source: https://github.com/KaTeX/KaTeX (npm package `katex`)
- Version: 0.19.1
- License: MIT (https://github.com/KaTeX/KaTeX/blob/main/LICENSE)
- Files: katex/katex.min.js, katex/katex.min.css, katex/auto-render.min.js, katex/fonts/* (60 font files)
- Used for rendering math (`$…$`, `$$…$$`, `\(...\)`, `\[…\]`).

## Mermaid
- Source: https://github.com/mermaid-js/mermaid (npm package `mermaid`)
- Version: 12.4.0
- License: MIT (https://github.com/mermaid-js/mermaid/blob/develop/LICENSE)
- Files: mermaid/mermaid.min.js
- Used for rendering Mermaid diagrams.

## noVNC (Bot Screen viewer)
- Source: https://github.com/novnc/noVNC (npm package `@novnc/novnc`, https://registry.npmjs.org/@novnc/novnc/-/novnc-1.7.0.tgz)
- Version: 1.7.0
- License: MPL-2.0 (https://github.com/novnc/noVNC/blob/master/LICENSE.txt); the library's source is at the link above.
- Files: botscreen/viewer.html, the Bot Screen viewer page (its header comment notes it was built by `scripts/bot-screen/build.sh` from `scripts/bot-screen/viewer.js` and noVNC 1.7.0, with kaishi00's small bridge, MIT).
  The page talks to the app through `window.webkit.messageHandlers.screen.postMessage`; Android defines that name in front of the page
  (`app/src/main/java/app/conduit/android/ui/BotScreenView.kt`), so the file stays as it is.
- Used for watching and taking over a bot's screen.

## Card runtime
- Source: https://github.com/kaishi00/hermes-conduit (`Conduit/Cards/card-runtime.js`, commit 4837b0b)
- License: MIT (© 2026 kaishi00)
- Files: cards/runtime.js, unchanged
- Used for running the code of interactive cards.

## iOS reference app
- Conduit for iOS is MIT-licensed (© 2026 kaishi00). Strings and behavior copied from a `<hermes-conduit checkout>` (upstream: https://github.com/kaishi00/hermes-conduit).
- See [`NOTICE.md`](../../../../NOTICE.md) at the repository root.

## Wake phrase model
- Source: https://github.com/k2-fsa/sherpa-onnx (release `kws-models`, `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`), by the k2-fsa authors
- License: Apache-2.0 (https://github.com/k2-fsa/sherpa-onnx/blob/master/LICENSE), as the model's own README states
- Files: wake/encoder.tflite, wake/joiner.tflite, wake/tokens.txt, converted by `tools/wake/convert.py`: the same network for one listener, with weights rounded to 8 bits
- Used for hearing the wake phrase on a locked phone. It runs on LiteRT (`com.google.ai.edge.litert:litert`, Apache-2.0).
- `voice/wake/PhraseSearch.kt` is sherpa-onnx's keyword search written in Kotlin, also Apache-2.0.
