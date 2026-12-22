package com.dazewell.gram.composer;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

/** Texts carry the caret as {@code |} and a selection as {@code [...]}. */
public class ComposerListEditingTest {

    private static final ComposerListEditing.ParagraphFilter ANY = (start, end) -> true;

    // Applies a plan the way ComposerLists.applyEdits does: from the end, then moves the caret.
    private static String apply(StringBuilder text, ComposerListEditing.Plan plan, int caret) {
        List<ComposerListEditing.Edit> edits = plan.edits();
        for (int i = edits.size() - 1; i >= 0; i--) {
            ComposerListEditing.Edit edit = edits.get(i);
            text.replace(edit.start(), edit.end(), edit.replacement());
        }
        if (!edits.isEmpty() && plan.caret() >= 0) {
            return text.insert(Math.min(plan.caret(), text.length()), "|").toString();
        }
        return edits.isEmpty() ? text.insert(caret, "|").toString() : text.toString();
    }

    private static String enter(String before) {
        int caret = before.indexOf('|');
        StringBuilder text = new StringBuilder(before).replace(caret, caret + 1, "\n");
        return apply(text, ComposerListEditing.enter(text, caret, ANY), caret + 1);
    }

    /** Without the caret, which a plain delete leaves to the field. */
    private static String delete(String before) {
        int start = before.indexOf('['), end = before.indexOf(']') - 1;
        StringBuilder text = new StringBuilder(before.replace("[", "").replace("]", ""));
        List<ComposerListEditing.Item> items = ComposerListEditing.items(text.toString(), ANY);
        text.delete(start, end);
        return apply(text, ComposerListEditing.delete(items, text, start, end), start).replace("|", "");
    }

    @Test
    public void enterContinuesTheList() {
        assertEquals("1. a\n2. |", enter("1. a|"));
        assertEquals("- a\n- |", enter("- a|"));
        assertEquals("* a\n* |", enter("* a|"));
        assertEquals("1. a\n2. b\n3. c\n4. d\n5. e\n6. f\n7. g\n8. h\n9. i\n10. |",
                enter("1. a\n2. b\n3. c\n4. d\n5. e\n6. f\n7. g\n8. h\n9. i|"));
    }

    @Test
    public void enterInTheMiddleRenumbersWhatFollows() {
        assertEquals("1. a\n2. |\n3. b\n4. c", enter("1. a|\n2. b\n3. c"));
        assertEquals("1. a\n2. |b\n3. c", enter("1. a|b\n2. c"));
    }

    @Test
    public void enterOnAnEmptyItemEndsTheList() {
        assertEquals("1. a\n|", enter("1. a\n2. |"));
        assertEquals("- a\n|", enter("- a\n- |"));
    }

    @Test
    public void enterOutsideAListAddsNothing() {
        assertEquals("a\n|", enter("a|"));
        assertEquals("1.a\n|", enter("1.a|"));
        assertEquals("\n|1. a", enter("|1. a"));
    }

    @Test
    public void deletingAnItemRenumbersTheRest() {
        assertEquals("1. a\n2. c\n3. d", delete("1. a\n[2. b\n]3. c\n4. d"));
        assertEquals("1. c", delete("[1. a\n2. b\n]3. c"));
    }

    @Test
    public void cuttingAnItemWithoutItsLineBreakLeavesNoGap() {
        assertEquals("1. a\n2. c", delete("1. a\n[2. b]\n3. c"));
    }

    @Test
    public void deletingTextInsideAnItemChangesNoNumbers() {
        assertEquals("1. a\n2. c\n3. d", delete("1. a\n2. [b]c\n3. d"));
    }

    @Test
    public void backspaceOnAnEmptyMarkerRemovesIt() {
        assertEquals("1. a\n", delete("1. a\n2.[ ]"));
        assertEquals("1. a\n2. c", delete("1. a\n2.[ ]\n3. c"));
    }

    @Test
    public void onlyRealListsCount() {
        assertEquals(0, ComposerListEditing.items("5. a", ANY).size());
        assertEquals(0, ComposerListEditing.items("0. a\n-a\n99999999999. a", ANY).size());
        assertEquals(1, ComposerListEditing.items("1. a\n3. b", ANY).size());
        assertEquals(0, ComposerListEditing.items("1. a", (start, end) -> false).size());
    }
}
