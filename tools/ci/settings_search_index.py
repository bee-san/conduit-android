#!/usr/bin/env python3
"""Settings search's index, read from the Settings pages' own sources.

Settings > search finds a setting by the words its row shows and opens its page
on it. Which cards a page draws, and the rows in them, is read here, so the
index can't drift from the pages. PAGES names the composables of each page.
They and the ones they call are walked in order: a call of a HEADINGS component
starts a card, a call of a ROWS component is a row in it. All of them can be
landed on, because they call Modifier.settingsSearchAnchor. A title that isn't
written out is left out, and so is what a page opens over itself.

The config pages (Approvals & safety, Memory & delegation, Advanced, and the
Hermes cards of Chat and Models & providers) are data, which the app searches
directly (SettingsSearch.kt).

    python3 tools/ci/settings_search_index.py    # after changing a Settings page

check_repo.py fails while the generated file is behind the pages.
"""

from __future__ import annotations

import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
UI = os.path.join(ROOT, "app/src/main/java/app/conduit/android/ui")
OUTPUT = os.path.join(UI, "SettingsSearchIndex.kt")
sys.path.insert(0, os.path.join(ROOT, "tools", "l10n"))
import ktlex  # noqa: E402

# (SettingsPage, the composables it draws, the card whose row opens them)
PAGES = [
    ("CHAT", ["ReplySpeedCard", "ChatDeviceSettingsCards"], None),
    ("VOICE", ["VoiceSettingsScreen"], None),
    ("VOICE", ["AssistantSettingsScreen"], "Digital assistant"),
    ("CALLS", ["CallsSettingsScreen"], None),
    ("MODELS", ["ModelDefaultsSection", "FallbackModelsSection", "HelperModelsSection"], None),
    ("PULSE", ["PulseSettingsSubpage"], None),
    ("HEALTH", ["HealthSettingsScreen"], None),
    ("LOCATION", ["LocationSettingsScreen"], None),
    ("PHONE", ["PhoneSettingsScreen"], None),
    ("SHORTCUTS", ["ShortcutInboxScreen"], None),
    ("SCREEN_QUESTION", ["ScreenQuestionSettingsScreen"], None),
    ("DIRECTORY", ["BotDirectorySettingsScreen"], None),
    ("APPEARANCE", ["AppearanceSettingsScreen"], None),
    ("NOTIFICATIONS", ["PairingScreen"], None),
    ("UPDATES", ["UpdatesSettingsContent"], None),
    ("CONNECTION", ["ConnectionSettingsScreen"], None),
    ("HELP", ["HelpPrivacyScreen"], None),
]
HEADINGS = {"ConduitSectionHeader", "SectionCard", "InfoSection", "DeviceSettingsCard", "LocationSectionCard", "AssistantSection"}
ROWS = {
    "SettingsToggleRow", "SettingsBadgeRow", "SettingsRowTitle", "SwitchRow", "ChoiceRow", "MenuRow", "VoiceIconLabel",
    "SegmentedSetting", "CallGapPickerRow", "WordListEditor", "NotificationTypeToggle", "settingsSearchAnchor",
}
NOT_ON_PAGE = re.compile(r"(Dialog|Sheet|Menu|Screen|Banner)$")

FUN = re.compile(r"^(?:(private|internal) )?fun (?:<[^>]*> )?([A-Z]\w*)\(", re.M)
CALL = re.compile(r"(?<!fun )\b(\w+)\s*[({]")
# `"…"` or `tr("…" + "…")`, once the words are blanked.
WORDS = re.compile(r'\s*(tr\(\s*)?" *"(\s*\+\s*" *")*\s*,?\s*(?(1)\))\s*')


class Source:
    def __init__(self, text: str):
        self.literals = ktlex.lex(text)
        code = list(text)
        for lit in self.literals:
            code[lit.start + 1:lit.end - 1] = " " * (lit.end - lit.start - 2)
        blank = lambda m: re.sub(r"[^\n]", " ", m.group(0))  # noqa: E731
        self.code = re.sub(r"//[^\n]*|/\*.*?\*/", blank, "".join(code), flags=re.S)

    def close(self, opening: int) -> int:
        """Index of the bracket that closes the one at `opening`."""
        depth = 0
        for i in range(opening, len(self.code)):
            depth += (self.code[i] in "([{") - (self.code[i] in ")]}")
            if depth == 0:
                return i
        return len(self.code)

    def call_end(self, opening: int) -> int:
        """Index after the call that opens at `opening`, its trailing lambda included."""
        end = self.close(opening) + 1
        trailing = re.compile(r"\s*\{").match(self.code, end)
        return self.close(trailing.end() - 1) + 1 if trailing and self.code[opening] == "(" else end

    def title(self, opening: int) -> str | None:
        """The words written out as a call's `title` or `label`, or as its first argument."""
        start, depth, first = opening + 1, 0, None
        for i in range(start, self.close(opening) + 1):
            c = self.code[i]
            if depth == 0 and c in ",)":
                named = re.match(r"\s*(\w+)\s*=(?!=)", self.code[start:i])
                if named and named.group(1) in ("title", "label"):
                    return self.words(start + named.end(), i)
                if first is None and not named:
                    first = (start, i)
                start = i + 1
            depth += (c in "([{") - (c in ")]}")
        return self.words(*first) if first else None

    def words(self, start: int, end: int) -> str | None:
        if not WORDS.fullmatch(self.code[start:end]):
            return None
        parts = [p for lit in self.literals if start <= lit.start < end for p in lit.parts]
        return None if any(kind == "e" for kind, _ in parts) else "".join(text for _, text in parts)


class Functions:
    """The composables under a directory. Private ones in two files can share a name, so a call finds its own file's first."""

    def __init__(self, directory: str = UI):
        self.private, self.shared = {}, {}
        for source, private, name, start, end in read_functions(directory):
            (self.private.setdefault(name, []) if private else self.shared.setdefault(name, [])).append((source, start, end))

    def find(self, name: str, caller: Source | None = None) -> tuple[Source, int, int] | None:
        own = [body for body in self.private.get(name, []) if caller is None or body[0] is caller]
        return (own + self.shared.get(name, []) + [None])[0]


def read_functions(directory: str):
    """(source, private, name, body start, body end) of each composable."""
    for folder, _, files in os.walk(directory):
        for name in sorted(files):
            if not name.endswith(".kt"):
                continue
            with open(os.path.join(folder, name), encoding="utf-8") as fh:
                source = Source(fh.read())
            for m in FUN.finditer(source.code):
                params_end = source.close(m.end() - 1)
                body = re.compile(r"[{=]").search(source.code, params_end)
                if body is None:
                    continue
                if body.group() == "{":
                    end = source.close(body.start())
                else:
                    end = re.compile(r"\n\n|\Z").search(source.code, body.end()).start()
                yield source, m.group(1) == "private", m.group(2), body.end(), end


def cards_of(functions: Functions, names: list[str]) -> list[tuple[str | None, list[str]]]:
    """[(card title, its rows)] in the order the composables draw them."""
    cards: list[tuple[str | None, list[str]]] = []
    seen = set()
    heading_only = False

    def walk(body: tuple[Source, int, int]) -> None:
        nonlocal heading_only
        source, start, end = body
        seen.add(body)
        skipped_to = start
        for m in CALL.finditer(source.code, start, end):
            called, opening = m.group(1), m.end() - 1
            if opening < skipped_to:
                continue
            if NOT_ON_PAGE.search(called):
                skipped_to = source.call_end(opening)
            elif called in HEADINGS or called in ROWS:
                if source.code[opening] != "(":
                    continue
                title = source.title(opening)
                if called in HEADINGS:
                    # A heading in a list item of its own names the card in the next one.
                    heading_only = source.code[source.close(opening) + 1:end].lstrip().startswith("}")
                    cards.append((title, []))
                elif title and title not in cards[-1][1]:
                    cards[-1][1].append(title)
            elif called == "item":
                if not heading_only:
                    cards.append((None, []))
                heading_only = False
            elif (inner := functions.find(called, source)) and inner not in seen:
                walk(inner)

    for name in names:
        cards.append((None, []))
        walk(functions.find(name))
    return [(title, rows) for title, rows in cards if title or rows]


def render(functions: Functions) -> str:
    quote = lambda s: '"' + re.sub(r'(["\\$])', r"\\\1", s) + '"'  # noqa: E731
    lines = [
        "package app.conduit.android.ui",
        "",
        "// Generated by tools/ci/settings_search_index.py from the Settings pages' sources: don't edit.",
        "// After adding, renaming or moving a card or row on a Settings page, run that script.",
        "",
        "/** Every card on the Settings pages with its rows, by the words they show. */",
        "internal val settingsSearchCards: List<SettingsSearchCard> = listOf(",
    ]
    for page, names, within in PAGES:
        for title, rows in cards_of(functions, names):
            args = [f"SettingsPage.{page}", quote(title) if title else "null"]
            if within:
                args.append(f"within = {quote(within)}")
            if rows:
                args.append(f"rows = listOf({', '.join(map(quote, rows))})")
            lines.append(f"    SettingsSearchCard({', '.join(args)}),")
    return "\n".join(lines + [")", ""])


def check(errors: list[str]) -> None:
    with open(OUTPUT, encoding="utf-8") as fh:
        if fh.read() != render(Functions()):
            errors.append("SettingsSearchIndex.kt is behind the Settings pages: run python3 tools/ci/settings_search_index.py")


if __name__ == "__main__":
    with open(OUTPUT, "w", encoding="utf-8") as fh:
        fh.write(render(Functions()))
