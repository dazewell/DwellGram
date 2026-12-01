package com.dazewell.gram.composer;

import android.R;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Editable;
import android.text.Layout;
import android.text.NoCopySpan;
import android.text.Selection;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.LeadingMarginSpan;
import android.text.style.UpdateLayout;
import android.view.inputmethod.BaseInputConnection;
import android.widget.EditText;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.utils.code.highlight.CodeHighlighting;

import java.util.List;
import java.util.function.BooleanSupplier;

import xyz.nextalone.nagram.NaConfig;

public final class ComposerLists {

    private record Change(CharSequence buffer, int start, int removed, int inserted, int newLength,
            List<ComposerListEditing.Item> itemsBeforeDeletion) {}

    private boolean suppressTextEdits;
    private boolean applying;
    private Change pending;

    public boolean isApplying() {
        return applying;
    }

    public void withoutTextEdits(Runnable action) {
        withoutTextEdits(() -> {
            action.run();
            return true;
        });
    }

    public boolean contextMenu(EditText field, int id, boolean inMessageField, BooleanSupplier action) {
        if (!inMessageField || !enabled()) {
            return action.getAsBoolean();
        }
        if (id == R.id.cut) {
            return cut(field, action);
        }
        if (id == R.id.paste || id == R.id.pasteAsPlainText || id == R.id.undo || id == R.id.redo) {
            return withoutTextEdits(action);
        }
        return action.getAsBoolean();
    }

    private boolean withoutTextEdits(BooleanSupplier action) {
        boolean wasSuppressed = suppressTextEdits;
        suppressTextEdits = true;
        try {
            return action.getAsBoolean();
        } finally {
            suppressTextEdits = wasSuppressed;
        }
    }

    private boolean cut(EditText field, BooleanSupplier action) {
        int start = Math.min(field.getSelectionStart(), field.getSelectionEnd());
        int end = Math.max(field.getSelectionStart(), field.getSelectionEnd());
        Editable before = field.getText();
        if (start < 0 || start == end || hasComposingText(before)) {
            return action.getAsBoolean();
        }
        // The field's Cut implementation replaces the entire Editable, losing the deleted range.
        String oldText = before.toString();
        List<ComposerListEditing.Item> oldItems = items(before);
        boolean handled = withoutTextEdits(action);
        Editable text = field.getText();
        if (handled && text.length() == oldText.length() - (end - start)
                && TextUtils.regionMatches(oldText, 0, text, 0, start)
                && TextUtils.regionMatches(oldText, end, text, start, oldText.length() - end)) {
            applyEdits(field, text, ComposerListEditing.delete(oldItems, text, start, end), start);
            refresh(field, true);
        }
        return handled;
    }

    public void beforeChange(CharSequence text, int start, int removed, int inserted, boolean userEdit) {
        pending = null;
        if (!userEdit || suppressTextEdits || applying || !enabled()
                || !(text instanceof Editable editable) || hasComposingText(editable)) {
            return;
        }
        if (removed == 0 && inserted == 1 || removed > 0 && inserted == 0) {
            pending = new Change(text, start, removed, inserted, text.length() - removed + inserted,
                    removed > 0 ? items(editable) : List.of());
        }
    }

    public void afterChange(EditText field, Editable text, boolean inMessageField, boolean allowTextEdits) {
        Change change = pending;
        pending = null;
        if (applying || field.getText() != text) {
            return;
        }
        boolean enabled = inMessageField && enabled();
        if (enabled && allowTextEdits && change != null && change.buffer == text
                && text.length() == change.newLength && !hasComposingText(text)) {
            if (change.inserted == 1 && text.charAt(change.start) == '\n') {
                int newline = change.start;
                // The parser removes the inserted newline. Span ranges are still in the live buffer.
                ComposerListEditing.Plan plan = ComposerListEditing.enter(text, newline,
                        (start, end) -> allowsList(text, start >= newline ? start + 1 : start,
                                end > newline ? end + 1 : end));
                applyEdits(field, text, plan, newline + 1);
            } else if (change.removed > 0) {
                applyEdits(field, text, ComposerListEditing.delete(change.itemsBeforeDeletion, text,
                        change.start, change.start + change.removed), change.start);
            }
        }
        refresh(field, inMessageField);
    }

    private void applyEdits(EditText field, Editable text, ComposerListEditing.Plan plan, int editCaret) {
        List<ComposerListEditing.Edit> edits = plan.edits();
        if (edits.isEmpty()) {
            return;
        }
        applying = true;
        field.beginBatchEdit();
        try {
            boolean moveCaret = plan.caret() >= 0 && Selection.getSelectionStart(text) == editCaret
                    && Selection.getSelectionEnd(text) == editCaret;
            // Replacing from the end keeps earlier offsets valid and preserves existing text spans.
            for (int i = edits.size() - 1; i >= 0 && field.getText() == text; i--) {
                ComposerListEditing.Edit edit = edits.get(i);
                text.replace(edit.start(), edit.end(), edit.replacement());
            }
            if (moveCaret && field.getText() == text) {
                Selection.setSelection(text, Math.min(plan.caret(), text.length()));
            }
        } finally {
            field.endBatchEdit();
            applying = false;
        }
    }

    public void refresh(EditText field, boolean inMessageField) {
        if (field == null) {
            return;
        }
        Editable text = field.getText();
        Indent[] existing = text.getSpans(0, text.length(), Indent.class);
        List<ComposerListEditing.Item> items = inMessageField && enabled() ? items(text) : List.of();
        int margin = AndroidUtilities.dp(6);
        if (matches(field, text, items, existing, margin)) {
            return;
        }
        for (Indent indent : existing) {
            text.removeSpan(indent);
        }
        for (ComposerListEditing.Item item : items) {
            text.setSpan(new Indent(margin, hangingMargin(field, text, item, margin)),
                    item.start(), Math.min(item.end() + 1, text.length()), Spanned.SPAN_PARAGRAPH);
        }
    }

    private static List<ComposerListEditing.Item> items(Spanned text) {
        return ComposerListEditing.items(text, (start, end) -> allowsList(text, start, end));
    }

    private static boolean allowsList(Spanned text, int start, int end) {
        return text.getSpans(start, end, CodeHighlighting.Span.class).length == 0;
    }

    private static boolean matches(EditText field, Editable text, List<ComposerListEditing.Item> items,
            Indent[] existing, int margin) {
        if (existing.length != items.size()) {
            return false;
        }
        for (int i = 0; i < existing.length; i++) {
            Indent indent = existing[i];
            ComposerListEditing.Item item = items.get(i);
            if (text.getSpanStart(indent) != item.start() || text.getSpanEnd(indent) != Math.min(item.end() + 1, text.length())
                    || indent.margin != margin || indent.hangingMargin != hangingMargin(field, text, item, margin)) {
                return false;
            }
        }
        return true;
    }

    private static int hangingMargin(EditText field, Editable text, ComposerListEditing.Item item, int margin) {
        return margin + (int) Math.ceil(field.getPaint().measureText(text, item.start(), item.prefixEnd()));
    }

    private static boolean hasComposingText(Editable text) {
        return BaseInputConnection.getComposingSpanStart(text) >= 0;
    }

    private static boolean enabled() {
        return NaConfig.INSTANCE.getComposerLists().Bool();
    }

    // UpdateLayout makes DynamicLayout reflow when only the paragraph margin changes.
    private record Indent(int margin, int hangingMargin) implements LeadingMarginSpan, UpdateLayout, NoCopySpan {
        @Override
        public int getLeadingMargin(boolean first) {
            return first ? margin : hangingMargin;
        }

        @Override
        public void drawLeadingMargin(Canvas canvas, Paint paint, int x, int dir, int top, int baseline,
                int bottom, CharSequence text, int start, int end, boolean first, Layout layout) {
        }
    }
}
