package com.dazewell.gram.videonote;

// All dimensions are in units of the preview diameter, after metadata rotation.
final class RoundFrame {
    static final long LIMIT_MS = 59_000;
    final float width, height;
    float zoom = 1, x, y;

    RoundFrame(int width, int height) {
        float side = Math.min(width, height);
        this.width = width / side;
        this.height = height / side;
    }

    void move(float dx, float dy, float scale) {
        zoom = Math.max(1, Math.min(4, zoom * scale));
        x = constrain(x + dx, width * zoom);
        y = constrain(y + dy, height * zoom);
    }

    private static float constrain(float value, float extent) {
        float limit = (extent - 1) / 2;
        return Math.max(-limit, Math.min(limit, value));
    }

    float offsetX() {
        return x / (width * zoom);
    }

    float offsetY() {
        return y / (height * zoom);
    }

    static long position(long duration, float progress) {
        return Math.round(duration * (double) Math.max(0, Math.min(1, progress)));
    }

    static long end(long duration, long start, float right) {
        return Math.min(start + LIMIT_MS, position(duration, right));
    }
}
