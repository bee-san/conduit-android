#!/usr/bin/env python3
"""Unit tests for tools/ci/settings_search_index.py."""

import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import settings_search_index as index  # noqa: E402

PAGE = '''
@Composable
fun DemoScreen(onBack: () -> Unit) {
    // ConduitSectionHeader(title = tr("In a comment"))
    item(key = "one") {
        ConduitSectionHeader(title = tr("Card"), horizontalPadding = 0.dp)
        SettingsToggleRow(
            subtitle = if (on) tr("Caption, with (brackets") else "",
            title = tr("Long " + "label"),
            onCheckedChange = { SettingsRowTitle(tr("Inside")) },
        )
        SettingsToggleRow(title = trf("%s left", 3))
    }
    item(key = "two-heading") { ConduitSectionHeader(title = tr("Split")) }
    item(key = "two") { SettingsRowTitle(tr("Below it")) }
    item(key = "three") { SettingsRowTitle(tr("On its own")) }
    Extra()
    DemoDialog { SettingsToggleRow(title = tr("Over the page")) }
}

@Composable
private fun Extra() = SectionCard(tr("Extra")) {
    MenuRow(label = tr("Choice"), value = "x")
}
'''


class SettingsSearchIndexTest(unittest.TestCase):
    def test_reads_the_cards_and_rows_a_page_draws(self):
        with tempfile.TemporaryDirectory() as tmp:
            with open(os.path.join(tmp, "Demo.kt"), "w", encoding="utf-8") as fh:
                fh.write(PAGE)
            cards = index.cards_of(index.Functions(tmp), ["DemoScreen"])
        self.assertEqual(cards, [
            ("Card", ["Long label", "Inside"]),
            ("Split", ["Below it"]),
            (None, ["On its own"]),
            ("Extra", ["Choice"]),
        ])

    def test_every_indexed_component_can_be_landed_on(self):
        functions = index.Functions()
        anchors = {"settingsSearchAnchor", "ConduitSectionHeader", "SettingsRowTitle"}
        # A toggle's data, drawn by the SettingsToggleRow below it.
        for name in (index.HEADINGS | index.ROWS) - {"settingsSearchAnchor", "NotificationTypeToggle"}:
            bodies = functions.private.get(name, []) + functions.shared.get(name, [])
            self.assertTrue(any(anchors & set(index.CALL.findall(source.code[start:end])) for source, start, end in bodies), name)

    def test_the_committed_index_is_up_to_date(self):
        errors = []
        index.check(errors)
        self.assertEqual(errors, [])


if __name__ == "__main__":
    unittest.main()
