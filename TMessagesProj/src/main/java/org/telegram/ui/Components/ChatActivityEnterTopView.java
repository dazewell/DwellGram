package org.telegram.ui.Components;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

public class ChatActivityEnterTopView extends FrameLayout {

    private View replyView;
    private EditView editView;
    private boolean editMode;

    public ChatActivityEnterTopView(Context context) {
        super(context);
    }

    // NagramX (#reply-strip-fix): extra room kept at the end of the reply row and the edit controls, on top of their own
    // margins, so they stay inside the MD3 reply strip. The close button keeps its place over the send column.
    private int contentEndReserve;

    public void setContentEndReserve(int reserve) {
        if (contentEndReserve != reserve) {
            contentEndReserve = reserve;
            requestLayout();
        }
    }

    @Override
    protected void measureChildWithMargins(View child, int widthSpec, int widthUsed, int heightSpec, int heightUsed) {
        final boolean content = child == replyView || child == editView;
        super.measureChildWithMargins(child, widthSpec, content ? widthUsed + contentEndReserve : widthUsed, heightSpec, heightUsed);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Beside a suggested post the edit controls are a fixed width held to the end, so they move rather than shrink.
        if (contentEndReserve != 0 && editView != null && ((LayoutParams) editView.getLayoutParams()).gravity == android.view.Gravity.RIGHT) {
            editView.offsetLeftAndRight(-contentEndReserve);
        }
    }

    public void addReplyView(View replyView, LayoutParams layoutParams) {
        if (this.replyView == null) {
            addView(this.replyView = replyView, layoutParams);
        }
    }

    public void addEditView(EditView editView, LayoutParams layoutParams) {
        if (this.editView == null) {
            this.editView = editView;
            editView.setVisibility(GONE);
            addView(editView, layoutParams);
        }
    }

    public void setEditMode(boolean editMode) {
        this.editMode = editMode;
        replyView.setVisibility(editMode ? GONE : VISIBLE);
        editView.setVisibility(editMode ? VISIBLE : GONE);
    }

    public void setEditSuggestionMode(boolean editMode) {
        setEditMode(editMode);
        if (editMode) {
            replyView.setVisibility(VISIBLE);
        }
        editView.buttons[0].setOnlyIconMode(editMode);
        editView.buttons[1].setOnlyIconMode(editMode);
    }

    public boolean isEditMode() {
        return editMode;
    }

    public View getReplyView() {
        return replyView;
    }

    public EditView getEditView() {
        return editView;
    }

    public static class EditView extends LinearLayout {

        private EditViewButton[] buttons = new EditViewButton[2];

        public EditView(Context context) {
            super(context);
        }

        public void addButton(EditViewButton button, LayoutParams layoutParams) {
            final int childCount = getChildCount();
            if (childCount < 2) {
                addView(buttons[childCount] = button, layoutParams);
            }
        }

        public EditViewButton[] getButtons() {
            return buttons;
        }

        public void updateColors() {
            for (EditViewButton button : buttons) {
                if (button != null) {
                    button.updateColors();
                }
            }
        }
    }

    public static abstract class EditViewButton extends LinearLayout {

        private ImageView imageView;
        private TextView textView;
        private Space space;
        private boolean editButton;

        public EditViewButton(Context context) {
            super(context);
        }

        public void addImageView(ImageView imageView, LayoutParams layoutParams) {
            if (this.imageView == null) {
                addView(this.imageView = imageView, layoutParams);
            }
        }

        public void addSpaceView(Space space, LayoutParams layoutParams) {
            if (this.space == null) {
                addView(this.space = space, layoutParams);
            }
        }

        public void addTextView(TextView textView, LayoutParams layoutParams) {
            if (this.textView == null) {
                addView(this.textView = textView, layoutParams);
            }
        }

        public ImageView getImageView() {
            return imageView;
        }

        public TextView getTextView() {
            return textView;
        }

        public void setEditButton(boolean editButton) {
            this.editButton = editButton;
        }

        public boolean isEditButton() {
            return editButton;
        }

        public void setOnlyIconMode(boolean onlyIconMode) {
            if (textView != null) {
                textView.setVisibility(onlyIconMode ? GONE : VISIBLE);
            }
            if (space != null) {
                space.setVisibility(onlyIconMode ? GONE : VISIBLE);
            }
        }

        public abstract void updateColors();
    }
}
