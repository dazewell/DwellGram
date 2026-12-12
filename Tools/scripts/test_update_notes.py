"""Unit tests for update_notes.py: which FEATURES.md text reaches the update offer."""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
from update_notes import (  # noqa: E402
    NOTHING_TO_SAY, Change, build_notes, clean_summary, clean_title, parse_features, to_html, visible_length)

OLD = parse_features("""# Features
## Chats
### Cursor <!-- #cursor --> <!-- #cursor-word -->

Drag to move the cursor. Off by default.

### Stub <!-- #stub -->

## Updates
""")
EXTENDED = parse_features("""### Cursor <!-- #cursor --> <!-- #cursor-word -->

Drag to move the cursor. Dragging past the last line goes to the end. Off by default.
""")
ADDED = OLD + parse_features("""### News tab <!-- #news -->

A tab for *News*.

<img height="1" src="x.png" />

| a | b |
<!-- #retired -->
""")


class UpdateNotesTests(unittest.TestCase):
    def test_new_entry_is_shown_whole_without_images_or_tables(self):
        notes = build_notes([Change("add news", ["news"], OLD, ADDED)])
        self.assertEqual(notes, "✨ <b>News tab</b>\nA tab for <i>News</i>.")

    def test_extended_entry_shows_only_what_was_added(self):
        notes = build_notes([Change("t", ["cursor"], OLD, EXTENDED)])
        self.assertEqual(notes, "🔧 <b>Cursor</b>\nDragging past the last line goes to the end.")

    def test_new_bare_heading_is_a_feature_not_a_fix(self):
        bare = OLD + parse_features("### Lists <!-- #lists -->\n")
        self.assertEqual(build_notes([Change("Add lists", ["lists"], OLD, bare)]), "✨ <b>Lists</b>\nAdd lists")

    def test_a_passing_mention_does_not_name_the_change(self):
        notes = build_notes([Change("Merge", ["x-fix", "x-fix", "cursor"], OLD, OLD)])
        self.assertTrue(notes.endswith("\n• Merge"))

    def test_untouched_or_bare_entry_lends_its_name_to_the_title(self):
        notes = build_notes([Change("Fix a", ["cursor-word"], OLD, OLD), Change("Fix b", ["stub"], OLD, OLD)])
        self.assertIn("• <b>Cursor:</b> Fix a", notes)
        self.assertIn("• <b>Stub:</b> Fix b", notes)

    def test_uncatalogued_tag_is_a_plain_bullet(self):
        self.assertTrue(build_notes([Change("Fix <x>", ["x-fix"], OLD, OLD)]).endswith("• Fix &lt;x&gt;"))

    def test_internal_changes_are_dropped_even_if_they_reword_an_entry(self):
        self.assertEqual(build_notes([Change("t", ["docs", "infra"], OLD, EXTENDED)]), NOTHING_TO_SAY)

    def test_reworded_by_an_unrelated_change_is_not_news(self):
        self.assertNotIn("Cursor", build_notes([Change("t", ["x-fix"], OLD, EXTENDED)]))

    def test_feature_tweaked_after_it_landed_is_still_new(self):
        notes = build_notes([Change("t", ["news"], OLD, ADDED), Change("Tweak", ["news"], ADDED, ADDED)])
        self.assertIn("✨ <b>News tab</b>", notes)
        self.assertIn("<b>News tab:</b> Tweak", notes)

    def test_stays_under_the_limit(self):
        many = [Change("y" * 150, ["x-fix"], OLD, OLD)] * 100
        notes = build_notes([Change("t", ["news"], OLD, ADDED)] + [
            Change(c.title, c.slugs, ADDED, ADDED) for c in many])
        self.assertLessEqual(visible_length(notes), 4000)
        self.assertIn("…and ", notes)
        self.assertIn("A tab for <i>News</i>.", notes)

    def test_headings_alone_stay_under_the_limit(self):
        many = parse_features("".join(
            f"### Feature {n} with a descriptive name here <!-- #f-{n} -->\n\nText.\n" for n in range(120)))
        notes = build_notes([Change("t", [f"f-{n}" for n in range(120)], OLD, many)])
        self.assertLessEqual(visible_length(notes), 4000)
        self.assertIn("Feature 0 ", notes)

    def test_titles_lose_tag_and_pr_number(self):
        self.assertEqual(clean_title("round the age #seen-at (#723)\n\nbody"), "Round the age")
        self.assertEqual(clean_title("Merge pull request #7 from a/b\n\nadd x"), "Add x")

    def test_summary_replaces_titles_only_without_feature_text(self):
        summary = "<b>🐛 Fixes</b>\n• Fixed the <i>thing</i>"
        fix = Change("Fix a", ["x-fix"], OLD, OLD)
        self.assertEqual(build_notes([fix], summary=summary), summary)
        with_feature = build_notes([fix, Change("t", ["news"], OLD, ADDED)], summary=summary)
        self.assertIn("• Fix a", with_feature)
        self.assertNotIn("thing", with_feature)
        self.assertEqual(build_notes([Change("t", ["infra"], OLD, OLD)], summary=summary), NOTHING_TO_SAY)

    def test_summary_never_hides_another_change(self):
        fixes = [Change("Fix a", ["a-fix"], OLD, OLD), Change("Fix b", ["b-fix"], OLD, OLD)]
        notes = build_notes(fixes, summary="• Fixed b")
        self.assertIn("• Fix a", notes)
        self.assertIn("• Fix b", notes)
        # The newest change is the internal one here, so the summary isn't about the fix.
        self.assertIn("• Fix a", build_notes([fixes[0], Change("t", ["infra"], OLD, OLD)], summary="• CI"))

    def test_unusable_summary_leaves_the_titles(self):
        for summary in ("", "Sorry, I can't help with that.", "**Fixes**\n• b", "• " + "x" * 4001):
            with self.subTest(summary=summary[:20]):
                self.assertIn("• Fix a", build_notes([Change("Fix a", ["x-fix"], OLD, OLD)], summary=summary))

    def test_summary_markup_is_made_safe(self):
        self.assertEqual(clean_summary('<b>F</b><br>• <a href="http://x">a</a> 2 &lt; 3'), "<b>F</b>\n• a 2 &lt; 3")
        self.assertEqual(clean_summary("<b>F\n• <i>a</b></i>"), "F\n• a")

    def test_markdown(self):
        self.assertEqual(to_html("**b** *i* `a*b*` [t](http://x) 2 < 3"),
                         "<b>b</b> <i>i</i> <code>a*b*</code> t 2 &lt; 3")


if __name__ == "__main__":
    unittest.main()
