package com.dazewell.gram.helpers;

import android.graphics.Paint;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.LiteMode;
import org.telegram.ui.ActionBar.Theme;

import xyz.nextalone.nagram.NaConfig;

public class InterfaceStyleController {
    private static final int FILTER_TAB_SELECTOR_ALPHA_LEGACY = 31;
    private static final int FILTER_TAB_SELECTOR_ALPHA_MD3 = 46;
    private static final int FILTER_TAB_SELECTOR_ALPHA_STROKE = 255;

    public static boolean isMaterialDesign3() {
        return !(LiteMode.isLiquidGlassSupported() && LiteMode.isEnabledSetting(LiteMode.FLAG_LIQUID_GLASS));
    }

    // Gates only the docked layout; the MD3 composer itself follows isMaterialDesign3().
    public static final boolean COMPOSER_STYLE_AVAILABLE = true;

    // The MD3 composer as a flat full-width panel on the bottom edge and the keyboard, instead of a floating island.
    public static boolean dockedComposer() {
        return COMPOSER_STYLE_AVAILABLE && isMaterialDesign3() && NaConfig.INSTANCE.getComposerLayoutStyle().Int() == COMPOSER_STYLE_DOCKED;
    }

    public static final int COMPOSER_STYLE_FLOATING = 0;
    public static final int COMPOSER_STYLE_DOCKED = 1;

    // Only the two known values; a stale or unknown stored value reads as floating.
    public static int composerStyle() {
        return NaConfig.INSTANCE.getComposerLayoutStyle().Int() == COMPOSER_STYLE_DOCKED ? COMPOSER_STYLE_DOCKED : COMPOSER_STYLE_FLOATING;
    }

    public static final int SEND_PLACEMENT_ROW = 0;
    public static final int SEND_PLACEMENT_FIELD = 1;

    // Only the two known values; a stale or unknown stored value reads as the tools row.
    public static int sendPlacement() {
        return NaConfig.INSTANCE.getComposerSendPlacement().Int() == SEND_PLACEMENT_FIELD ? SEND_PLACEMENT_FIELD : SEND_PLACEMENT_ROW;
    }

    // Send and mic ride up beside the open field, leaving the tools row to the toolbar buttons. Both interface styles.
    public static boolean sendBesideField() {
        return sendPlacement() == SEND_PLACEMENT_FIELD;
    }

    // A stadium panel whose selected highlight covers the whole tab, label included.
    public static boolean roundedBottomNavigation() {
        return isMaterialDesign3() && NaConfig.INSTANCE.getInterfaceStyleRoundedNavigation().Bool();
    }

    // Solid Classic/Day chat header and chat-list top bar, rendered by InterfaceStyleSolidHeader.
    public static final boolean MATCH_CLASSIC_DAY_HEADER_AVAILABLE = true;

    public static int filterTabSelectorAlpha(boolean strokeStyle) {
        if (strokeStyle) {
            return FILTER_TAB_SELECTOR_ALPHA_STROKE;
        }
        if (isMaterialDesign3()) {
            return FILTER_TAB_SELECTOR_ALPHA_MD3;
        }
        // Extera/Gboard put the glass strip on a tonal panel, where the legacy alpha reads as grey.
        return exteraFamily() ? FILTER_TAB_SELECTOR_ALPHA_MD3 : FILTER_TAB_SELECTOR_ALPHA_LEGACY;
    }

    private static final float TONAL_TOP_PANEL_LIGHT = 0.05f;
    private static final float TONAL_TOP_PANEL_DARK = 0.07f;

    private static boolean exteraFamily() {
        final Theme.ThemeInfo theme = Theme.getActiveTheme();
        return theme != null && theme.isExteraFamily();
    }

    // Glass chat-list top panels (folder strip, scrolled search field) drawn flat, without the floating edge and shadow.
    // Extera/Gboard pages are flat surfaces, so a floating white panel stands out of them.
    public static boolean flatChatListTopPanel() {
        return isMaterialDesign3() || exteraFamily();
    }

    // The fill the resting search field above already uses, so the strip reads as the same surface. Null keeps glass.
    public static Integer tonalChatListTopPanelColor(Theme.ResourcesProvider resourcesProvider, boolean isDark) {
        if (isMaterialDesign3() || !exteraFamily()) {
            return null;
        }
        final int page = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider), 255);
        final int ink = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider), 255);
        return ColorUtils.blendARGB(page, ink, isDark ? TONAL_TOP_PANEL_DARK : TONAL_TOP_PANEL_LIGHT);
    }

    private static final float PANEL_DIVIDER_ON_SURFACE_BLEND = 0.12f;
    private static final Paint panelDividerPaint = new Paint();

    // MD3 outline-variant: the surface the line sits on, nudged 12% towards its text colour.
    // Theme dividers are pure black in Night/AMOLED, which is far too loud for a panel edge.
    public static Paint panelDividerPaint(int surfaceColor, Theme.ResourcesProvider resourcesProvider) {
        final int onSurface = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        panelDividerPaint.setColor(ColorUtils.blendARGB(ColorUtils.setAlphaComponent(surfaceColor, 255), ColorUtils.setAlphaComponent(onSurface, 255), PANEL_DIVIDER_ON_SURFACE_BLEND));
        return panelDividerPaint;
    }

    public static int chatHeaderSurfaceColor(Theme.ResourcesProvider resourcesProvider) {
        final boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
        return Theme.getColor(isDark ? Theme.key_actionBarDefault : Theme.key_chat_topPanelBackground, resourcesProvider);
    }
}
