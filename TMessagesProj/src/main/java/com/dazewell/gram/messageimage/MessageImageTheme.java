package com.dazewell.gram.messageimage;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.util.SparseIntArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * The card drawn in a look other than the chat's: the user's own app theme in the opposite light/dark mode, or
 * Telegram's stock light theme. Built once per sheet and handed to every rebuilt card.
 * Shaped after ChatActivity.ThemeDelegate.initDrawables/initPaints, which the cell expects of a chat's provider:
 * every themed drawable and paint gets its own copy tinted from this table, so ticks, icons and service chips
 * match the bubbles rather than the app.
 */
final class MessageImageTheme implements Theme.ResourcesProvider {

    final Drawable wallpaper;
    private final boolean dark;
    private final Theme.ResourcesProvider chat;
    private final SparseIntArray colors; // null: Telegram's stock light theme, which is Theme's default table
    private final int serviceColor, serviceSelectedColor;
    private final HashMap<String, Drawable> drawables = new HashMap<>();
    private final HashMap<String, Paint> paints = new HashMap<>();
    private ColorFilter emojiColorFilter;

    /** The user's own day or night app theme, whichever the chat is not showing now, on that theme's wallpaper. */
    static MessageImageTheme alternate(ChatActivity chat) {
        boolean dark = !chat.themeDelegate.isDark();
        Theme.ThemeInfo theme = alternateTheme(dark);
        String[] wallpaperLink = new String[1];
        SparseIntArray colors = themeColors(theme, wallpaperLink);
        // TEMP probe, removed in its own commit: which theme and wallpaper inputs Alternate saw on the device.
        android.util.Log.i("NAX_SMOKE_message-image", "NAX_SMOKE_message-image BEGIN build=" + org.telegram.messenger.BuildVars.BUILD_VERSION_STRING + " app=" + ApplicationLoader.applicationContext.getPackageName());
        Theme.ThemeInfo active = Theme.getActiveTheme();
        SharedPreferences prefs = ApplicationLoader.applicationContext.getSharedPreferences("themeconfig", Activity.MODE_PRIVATE);
        Theme.ThemeAccent accent = theme.getAccent(false);
        android.util.Log.i("NAX_SMOKE_message-image", "NAX_SMOKE_message-image THEME chatDark=" + !dark + " active=" + (active == null ? null : active.getKey()) + "/" + (active != null && active.isDark())
            + " day=" + (Theme.getCurrentTheme() == null ? null : Theme.getCurrentTheme().getKey()) + " night=" + (Theme.getCurrentNightTheme() == null ? null : Theme.getCurrentNightTheme().getKey())
            + " lastDay=" + prefs.getString("lastDayTheme", null) + " lastDark=" + prefs.getString("lastDarkTheme", null)
            + " picked=" + theme.getKey() + " accentId=" + theme.currentAccentId + " accents=" + (theme.themeAccents == null ? -1 : theme.themeAccents.size())
            + " accent=" + (accent != null) + " link=" + (wallpaperLink[0] != null) + " offset=" + colors.get(Theme.key_wallpaperFileOffset, -1) + " bg=" + Integer.toHexString(colors.get(Theme.key_chat_wallpaper)));
        android.util.Log.i("NAX_SMOKE_message-image", "NAX_SMOKE_message-image OVERRIDE accentOwp=" + describe(accent != null ? accent.overrideWallpaper : null) + " themeOwp=" + describe(theme.overrideWallpaper)
            + " accentFile=" + (accent != null && accent.getPathToWallpaper() != null && accent.getPathToWallpaper().exists()));
        Drawable wallpaper = themeWallpaper(theme, colors, wallpaperLink[0]);
        android.util.Log.i("NAX_SMOKE_message-image", "NAX_SMOKE_message-image END wallpaper=" + (wallpaper == null ? null : wallpaper.getClass().getSimpleName()));
        return new MessageImageTheme(chat, dark, colors, wallpaper);
    }

    private static String describe(Theme.OverrideWallpaperInfo info) { // TEMP probe
        if (info == null) {
            return "null";
        }
        File file = info.fileName == null ? null : new File(ApplicationLoader.getFilesDirFixed(), info.fileName);
        return "{default=" + info.isDefault() + " color=" + info.isColor() + " c=" + Integer.toHexString(info.color) + " g1=" + (info.gradientColor1 != 0) + " g2=" + (info.gradientColor2 != 0)
            + " slug=" + (info.slug == null ? null : info.slug.length()) + " file=" + (file != null && file.exists()) + "}";
    }

    /**
     * The theme the chat's own day/night switch would go to (ChatActivity.ThemeDelegate.setCurrentTheme): the last
     * day or dark theme the user picked. Not EmojiThemes.getDefaultThemeInfo, whose dark side is the auto-night
     * theme, a separate setting that is often left at stock Dark Blue. Only read here, so the live object is fine.
     */
    private static Theme.ThemeInfo alternateTheme(boolean dark) {
        Theme.ThemeInfo active = Theme.getActiveTheme();
        if (active != null && active.isDark() == dark) {
            return active;
        }
        SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("themeconfig", Activity.MODE_PRIVATE);
        Theme.ThemeInfo theme = Theme.getTheme(preferences.getString(dark ? "lastDarkTheme" : "lastDayTheme", null));
        return theme != null && theme.isDark() == dark ? theme : Theme.getTheme(dark ? "Dark Blue" : "Blue");
    }

    /** The theme file's colours with its accent on top (EmojiThemes.getPreviewColors), keeping the wallpaper link. */
    private static SparseIntArray themeColors(Theme.ThemeInfo theme, String[] wallpaperLink) {
        SparseIntArray noAccent = null;
        if (theme.pathToFile != null) {
            noAccent = Theme.getThemeFileValues(new File(theme.pathToFile), null, wallpaperLink);
        } else if (theme.assetName != null) {
            noAccent = Theme.getThemeFileValues(null, theme.assetName, wallpaperLink);
        }
        if (noAccent == null) {
            noAccent = new SparseIntArray();
        }
        SparseIntArray colors = noAccent.clone();
        Theme.ThemeAccent accent = theme.getAccent(false);
        if (accent != null) {
            accent.fillAccentColors(noAccent, colors);
        }
        return colors;
    }

    /**
     * The background the app shows for this theme, built from the same inputs Theme.loadWallpaper uses for the
     * active one: the wallpaper the user set (kept on the theme and its accent), else the accent's pattern on the
     * theme's colours. PreviewView's shortcut drops the theme file's own wallpaper colours and lands on the stock
     * background. The embedded-file offset is left out: that branch of createBackgroundDrawable writes the app's
     * static wallpaper.
     */
    private static Drawable themeWallpaper(Theme.ThemeInfo theme, SparseIntArray colors, String wallpaperLink) {
        Theme.ThemeAccent accent = theme.getAccent(false);
        // The accent's copy first: the theme-level one is synced only when the accent is applied
        // (ThemeInfo.setCurrentAccentId), so on a theme that is not showing it can be a stale accent's wallpaper.
        Theme.OverrideWallpaperInfo override = accent != null ? accent.overrideWallpaper : theme.overrideWallpaper;
        File file = null;
        boolean motion = false;
        TLRPC.Document document = null;
        if (accent != null) {
            file = accent.getPathToWallpaper();
            motion = accent.patternMotion;
            if (accent.info != null && accent.info.settings.size() > 0) {
                TLRPC.ThemeSettings settings = accent.info.settings.get(0);
                if (settings != null && settings.wallpaper != null) {
                    document = settings.wallpaper.document;
                }
            }
        }
        int intensity = override != null ? (int) (override.intensity * 100) : (int) (accent != null ? accent.patternIntensity * 100 : theme.patternIntensity);
        boolean defaultTheme = theme.firstAccentIsDefault && theme.currentAccentId == Theme.DEFALT_THEME_ACCENT_ID;
        Theme.BackgroundDrawableSettings settings = Theme.createBackgroundDrawable(theme, override, colors, file, wallpaperLink, -1, intensity, 0, defaultTheme, false, false, motion, document, true);
        return settings.themedWallpaper != null ? settings.themedWallpaper : settings.wallpaper;
    }

    /**
     * Telegram's stock theme and background. The app answers the stock theme from Theme.getDefaultColor rather than
     * a theme file (Theme.getColorFromTable), so this does too.
     */
    static MessageImageTheme stock(ChatActivity chat) {
        return new MessageImageTheme(chat, false, null, Theme.createDefaultWallpaper());
    }

    private MessageImageTheme(ChatActivity chat, boolean dark, SparseIntArray colors, Drawable wallpaper) {
        this.chat = chat.themeDelegate;
        this.dark = dark;
        this.colors = colors;
        this.wallpaper = wallpaper;
        // The service colour comes from the wallpaper, as the chat computes it (ThemeDelegate.initServiceMessageColors).
        int[] service = AndroidUtilities.calcDrawableColor(wallpaper);
        serviceColor = service[0];
        serviceSelectedColor = service[1];
        initDrawables();
        initPaints();
    }

    private void initDrawables() {
        for (Map.Entry<String, Drawable> entry : Theme.getThemeDrawablesMap().entrySet()) {
            Drawable drawable;
            switch (entry.getKey()) {
                case Theme.key_drawable_msgIn:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, false, false, this);
                    break;
                case Theme.key_drawable_msgInSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, false, true, this);
                    break;
                case Theme.key_drawable_msgInMedia:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, false, false, this);
                    break;
                case Theme.key_drawable_msgInMediaSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, false, true, this);
                    break;
                case Theme.key_drawable_msgOut:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, true, false, this);
                    break;
                case Theme.key_drawable_msgOutSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, true, true, this);
                    break;
                case Theme.key_drawable_msgOutMedia:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, true, false, this);
                    break;
                case Theme.key_drawable_msgOutMediaSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, true, true, this);
                    break;
                default:
                    Drawable.ConstantState state = entry.getValue().getConstantState();
                    drawable = state != null ? state.newDrawable().mutate() : null;
                    int colorKey = Theme.getThemeDrawableColorKey(entry.getKey());
                    if (drawable != null && colorKey >= 0) {
                        Theme.setDrawableColor(drawable, getColor(colorKey));
                    }
            }
            if (drawable != null) {
                drawables.put(entry.getKey(), drawable);
            }
        }
        // Outgoing gradient bubbles regenerate a static bitmap shared by slot (MessageDrawable.motionBackground). The
        // live chat behind the sheet uses slot 0, so the two would keep repainting it in each other's colours. Slot 2
        // belongs to the theme preview screen, which is never up at the same time as this sheet.
        for (String key : new String[]{Theme.key_drawable_msgOut, Theme.key_drawable_msgOutSelected, Theme.key_drawable_msgOutMedia, Theme.key_drawable_msgOutMediaSelected}) {
            Drawable drawable = drawables.get(key);
            if (drawable instanceof MessageDrawable) {
                ((MessageDrawable) drawable).themePreview = true;
            }
        }
    }

    private void initPaints() {
        for (Map.Entry<String, Paint> entry : Theme.getThemePaintsMap().entrySet()) {
            Paint old = entry.getValue();
            Paint paint;
            if (old instanceof TextPaint) {
                paint = new TextPaint();
                paint.setTextSize(old.getTextSize());
                paint.setTypeface(old.getTypeface());
            } else {
                paint = new Paint();
            }
            if ((old.getFlags() & Paint.ANTI_ALIAS_FLAG) != 0) {
                paint.setFlags(Paint.ANTI_ALIAS_FLAG);
            }
            int colorKey = Theme.getThemePaintColorKey(entry.getKey());
            if (colorKey >= 0 && !Theme.key_paint_chatActionBackgroundDarken.equals(entry.getKey())) {
                paint.setColor(getColor(colorKey));
            }
            paints.put(entry.getKey(), paint);
        }
    }

    /** Theme's own lookup order (Theme.getColorFromTable): the table, then the key's fallback, then the default. */
    @Override
    public int getColor(int key) {
        if (key == Theme.key_chat_serviceBackground) {
            return serviceColor;
        }
        if (key == Theme.key_chat_serviceBackgroundSelected) {
            return serviceSelectedColor;
        }
        if (colors != null) {
            int index = colors.indexOfKey(key);
            if (index >= 0) {
                return colors.valueAt(index);
            }
            int fallback = Theme.getFallbackKeys().get(key, -1);
            if (fallback != -1 && (index = colors.indexOfKey(fallback)) >= 0) {
                return colors.valueAt(index);
            }
        }
        return Theme.getDefaultColor(key);
    }

    @Override
    public Drawable getDrawable(String drawableKey) {
        Drawable drawable = drawables.get(drawableKey);
        return drawable != null ? drawable : Theme.getThemeDrawable(drawableKey);
    }

    @Override
    public Paint getPaint(String paintKey) {
        Paint paint = paints.get(paintKey);
        return paint != null ? paint : Theme.getThemePaint(paintKey);
    }

    @Override
    public boolean isDark() {
        return dark;
    }

    @Override
    public boolean isMonet() {
        return false; // Monet is the app's own palette, not this one
    }

    @Override
    public ColorFilter getAnimatedEmojiColorFilter() {
        if (emojiColorFilter == null) {
            // as Theme builds chat_animatedEmojiTextColorFilter for the app
            emojiColorFilter = new PorterDuffColorFilter(getColor(Theme.key_windowBackgroundWhiteBlackText), PorterDuff.Mode.SRC_IN);
        }
        return emojiColorFilter;
    }

    @Override
    public boolean isCompactMode() {
        return chat.isCompactMode(); // compact is per chat; the card lays out like the chat it came from
    }
}
