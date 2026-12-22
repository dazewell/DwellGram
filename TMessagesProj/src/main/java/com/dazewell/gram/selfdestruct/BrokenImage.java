package com.dazewell.gram.selfdestruct;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;

import java.io.File;
import java.io.FileOutputStream;

/** The picture an app shows when an image can't be loaded: a grey field with a torn photo on it. Any thread. */
final class BrokenImage {

    private static final int BACKGROUND = 0xFFE8EAED;
    private static final int GLYPH = 0xFFA6ADB7;
    private static final int MAX_SIDE = 800;
    private static final int MIN_SIDE = 320;
    /** where the tear crosses the glyph, top to bottom, in glyph widths */
    private static final float[] TEAR_X = {0.60f, 0.46f, 0.60f, 0.44f, 0.54f};

    private BrokenImage() {}

    /** In the shape of the picture it replaces, so the message keeps its size. Null when it can't be written. */
    static File create(int width, int height) {
        float scale = MAX_SIDE / (float) Math.max(width, height);
        int w = Math.max(MIN_SIDE, Math.round(width * scale));
        int h = Math.max(MIN_SIDE, Math.round(height * scale));
        Bitmap bitmap = null;
        try {
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            draw(new Canvas(bitmap), w, h);
            File file = new File(AndroidUtilities.getCacheDir(), "image_" + System.nanoTime() + ".jpg");
            try (FileOutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 87, out);
            }
            return file;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        } finally {
            if (bitmap != null) bitmap.recycle();
        }
    }

    private static void draw(Canvas canvas, int w, int h) {
        canvas.drawColor(BACKGROUND);
        float gw = Math.min(w, h) * 0.34f;
        float gh = gw * 0.8f;
        float gap = gw * 0.045f;
        canvas.translate((w - gw) / 2f, (h - gh) / 2f);
        for (int side = -1; side <= 1; side += 2) {
            canvas.save();
            // each half slides away from the tear, the right one a little lower
            canvas.translate(side * gap, side > 0 ? gap * 1.4f : 0);
            canvas.clipPath(half(gw, gh, side));
            photo(canvas, gw, gh);
            canvas.restore();
        }
    }

    private static Path half(float gw, float gh, int side) {
        Path path = new Path();
        float edge = side < 0 ? -gw : 2 * gw;
        path.moveTo(edge, -gh);
        path.lineTo(TEAR_X[0] * gw, -gh);
        int steps = TEAR_X.length - 1;
        for (int i = 0; i <= steps; i++) path.lineTo(TEAR_X[i] * gw, gh * i / steps);
        path.lineTo(TEAR_X[steps] * gw, 2 * gh);
        path.lineTo(edge, 2 * gh);
        path.close();
        return path;
    }

    private static void photo(Canvas canvas, float gw, float gh) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(GLYPH);
        float stroke = gw * 0.07f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        RectF frame = new RectF(stroke / 2, stroke / 2, gw - stroke / 2, gh - stroke / 2);
        canvas.drawRoundRect(frame, gw * 0.09f, gw * 0.09f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(gw * 0.29f, gh * 0.33f, gw * 0.075f, paint);
        Path hills = new Path();
        hills.moveTo(gw * 0.15f, gh * 0.80f);
        hills.lineTo(gw * 0.36f, gh * 0.52f);
        hills.lineTo(gw * 0.47f, gh * 0.65f);
        hills.lineTo(gw * 0.67f, gh * 0.38f);
        hills.lineTo(gw * 0.85f, gh * 0.64f);
        hills.lineTo(gw * 0.85f, gh * 0.80f);
        hills.close();
        canvas.drawPath(hills, paint);
    }
}
