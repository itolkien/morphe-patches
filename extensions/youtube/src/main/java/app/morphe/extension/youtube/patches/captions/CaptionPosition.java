/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.text.Spanned;
import android.text.style.CharacterStyle;
import android.text.style.ParagraphStyle;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.VerticalBounds;
import app.morphe.extension.youtube.settings.Settings;

/** Moves the measured caption windows together inside the native subtitle viewport. */
public final class CaptionPosition {
    private static final Map<View, Translation> translations = new WeakHashMap<>();

    public interface Viewport {
        int patch_getCaptionSafeInset(int dimension);

        int patch_getCaptionSafeSize(int dimension);

        default float patch_getCaptionUserScale() {
            return Float.NaN;
        }
    }

    /** Only installed when the alternate native reservation contract is recognized. */
    public interface AlternateViewport {
        int patch_getCaptionLeftReservation();
        int patch_getCaptionRightReservation();
    }

    static boolean supportsPublisherViewport(ViewGroup parent) {
        return parent instanceof Viewport || parent instanceof AlternateViewport;
    }

    private record Translation(float nativeValue, float appliedValue) {}

    private CaptionPosition() {}

    static boolean isEnabled() {
        return position() >= 0;
    }

    static boolean hasCustomPosition() {
        return isEnabled() || !translations.isEmpty();
    }

    private static int position() {
        return SeekBarPreference.clampToRange(CaptionViewportPatch.useBilingualAppearance()
                ? Settings.BILINGUAL_CAPTION_POSITION : Settings.CAPTION_POSITION);
    }

    /** Authored non-default windows must not follow the Watch player's control-avoidance animation. */
    public static boolean preservePublisherAnchor(Object cue) {
        return CaptionViewportPatch.isRegularCaptionViewport()
                && !CaptionTracks.dualCaptionEnabled()
                && NativeCaptionFormatting.hasPublisherPlacement(cue)
                && cue instanceof StableCaptionBlocks.Cue nativeCue
                && !nativeCue.patch_hasDefaultCaptionPlacement();
    }

    /** Only explicit static horizontal publisher placement uses the Web safe area. */
    public static boolean useWebPublisherPlacement(Object object) {
        if (!preservePublisherAnchor(object) || !(object instanceof NativeCaptionFormatting.Cue cue)
                || cue.patch_getPublisherHorizontalPercent() < 0) return false;
        var style = cue.patch_getCaptionStyle();
        var window = style == null ? null : style.patch_getPublisherWindowStyle();
        return window == null || !window.directionalDrawing();
    }

    static int alternatePublisherWidth(ViewGroup parent, NativeCaptionFormatting.Cue cue) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q
                || !(parent instanceof AlternateViewport viewport) || !useWebPublisherPlacement(cue)
                || cue.patch_getPublisherVerticalPercent() < 0
                || cue.patch_getPublisherVerticalPercent() > 100) return -1;
        return CaptionViewportPolicy.alternatePublisherWebWidth(parent.getMeasuredWidth(),
                cue.patch_getPublisherAnchor(), cue.patch_getPublisherHorizontalPercent(),
                viewport.patch_getCaptionLeftReservation(), viewport.patch_getCaptionRightReservation());
    }

    public static boolean containsPublisherPlacement(List<?> cues) {
        if (cues == null) return false;
        for (Object cue : cues) if (preservePublisherAnchor(cue)) return true;
        return false;
    }

    public static int publisherWebInset(int dimension) {
        return CaptionViewportPolicy.publisherWebInset(dimension);
    }

    public static int publisherWebSafeSize(int dimension) {
        return CaptionViewportPolicy.publisherWebSafeSize(dimension);
    }

    static boolean hasDefaultPlacement(View view) {
        return view instanceof StableCaptionBlocks.Window window
                && window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue
                && cue.patch_hasDefaultCaptionPlacement() && !hasPublisherFormatting(cue);
    }

    static boolean hasDefaultHorizontalPlacement(View view) {
        return view instanceof StableCaptionBlocks.Window window
                && window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue
                && cue.patch_hasDefaultCaptionHorizontalPlacement() && !hasPublisherFormatting(cue);
    }

    private static boolean hasPublisherFormatting(StableCaptionBlocks.Cue cue) {
        if (NativeCaptionFormatting.hasPublisherPlacement(cue) || cue.patch_hasAuthoredCaptionBackground() || NativeCaptionFormatting.hasSegmentBackgrounds(cue)
                || NativeCaptionFormatting.hasVisibleWindowStyle(cue)) return true;
        CharSequence text = cue.patch_getOriginalCaptionFull();
        return text instanceof Spanned spans && (spans.getSpans(0, text.length(), CharacterStyle.class).length != 0
                || spans.getSpans(0, text.length(), ParagraphStyle.class).length != 0);
    }

    static VerticalBounds safeVerticalBounds(ViewGroup parent, int height) {
        int inset = 0, safeHeight = height;
        if (parent instanceof Viewport viewport) {
            inset = viewport.patch_getCaptionSafeInset(height);
            safeHeight = viewport.patch_getCaptionSafeSize(height);
        }
        Bounds clip = CaptionViewportPatch.positionClip(parent);
        if (clip == null) return new VerticalBounds(0, 0);
        return CaptionViewportPolicy.verticalBounds(height, parent.getPaddingTop(), parent.getPaddingBottom(),
                inset, safeHeight).intersect(clip);
    }

    /** Uses the active cue rather than the cue last bound to a reused window. */
    public static void applyAlternatePublisherPositions(ViewGroup parent, SparseArray<?> cues, SparseArray<?> windows) {
        int width = parent.getWidth(), height = parent.getHeight();
        if (width <= 0) return;

        for (int i = 0; i < cues.size(); i++) {
            if (!(cues.valueAt(i) instanceof NativeCaptionFormatting.Cue cue) || !cue.patch_hasPublisherPlacement()
                    || !(windows.get(cues.keyAt(i)) instanceof View window)
                    || window.getParent() != parent || window.getVisibility() != View.VISIBLE
                    || window.isLayoutRequested()) continue;

            int current = window.getLeft();
            int anchor = cue.patch_getPublisherAnchor();
            boolean web = alternatePublisherWidth(parent, cue)
                    > window.getPaddingLeft() + window.getPaddingRight();
            int left = web
                    ? CaptionViewportPolicy.publisherWebPosition(width, window.getWidth(), anchor & 7,
                            cue.patch_getPublisherHorizontalPercent(), current)
                    : CaptionViewportPolicy.publisherWindowLeft(width, window.getWidth(), anchor,
                            cue.patch_getPublisherHorizontalPercent(), current);
            if (left != current) window.offsetLeftAndRight(left - current);
            if (web) {
                int top = window.getTop();
                int target = CaptionViewportPolicy.publisherWebPosition(height, window.getHeight(),
                        (anchor >> 3) & 7, cue.patch_getPublisherVerticalPercent(), top);
                if (target != top) window.offsetTopAndBottom(target - top);
            }
        }
    }

    public static void onAlternateViewportLayout(ViewGroup parent) {
        if (parent instanceof AlternateViewport) CaptionViewportPatch.onViewportLayout(parent);
    }

    static void alignHorizontally(ViewGroup parent) {
        Bounds content = CaptionViewportPatch.contentBounds(parent);
        if (content == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!isVisibleCaptionWindow(child) || !hasDefaultHorizontalPlacement(child)) continue;
            int currentLeft = child.getLeft();
            int left = CaptionViewportPolicy.centeredWindowLeft(content, currentLeft, child.getWidth());
            if (left != currentLeft) child.offsetLeftAndRight(left - currentLeft);
            if (CaptionWidthTrace.enabled()) {
                CaptionWidthTrace.log("placement", "window=" + CaptionWidthTrace.id(child) + " video=" + content
                        + " x=" + currentLeft + "->" + left + " width=" + child.getWidth());
            }
        }
    }

    static void apply(ViewGroup parent) {
        int position = position();
        float offset = 0;
        if (position >= 0 && parent instanceof Viewport && CaptionViewportPatch.isRegularCaptionViewport()) {
            float top = Float.POSITIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                if (!isVisibleCaptionWindow(child)) continue;
                if (!hasDefaultPlacement(child)) {
                    // Leave a group containing an authored window at its native placement.
                    top = Float.POSITIVE_INFINITY;
                    bottom = Float.NEGATIVE_INFINITY;
                    break;
                }
                float origin = child.getTop() + nativeTranslation(child);
                float scale = child.getScaleY();
                float pivotOffset = child.getPivotY() * (1 - scale);
                top = Math.min(top, origin + pivotOffset);
                bottom = Math.max(bottom, origin + pivotOffset + child.getHeight() * scale);
            }
            VerticalBounds safe = safeVerticalBounds(parent, parent.getHeight());
            offset = CaptionViewportPolicy.positionOffset(position, top, bottom, safe.top(), safe.bottom());
        }

        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!(child instanceof StableCaptionBlocks.Window)) continue;
            float nativeValue = nativeTranslation(child);
            float applied = isVisibleCaptionWindow(child) ? nativeValue + offset : nativeValue;
            if (applied != child.getTranslationY()) child.setTranslationY(applied);
            if (applied == nativeValue) translations.remove(child);
            else translations.put(child, new Translation(nativeValue, applied));
        }
    }

    private static boolean isVisibleCaptionWindow(View view) {
        return view instanceof StableCaptionBlocks.Window && view.getVisibility() == View.VISIBLE
                && view.getHeight() > 0;
    }

    private static float nativeTranslation(View view) {
        float current = view.getTranslationY();
        Translation previous = translations.get(view);
        return previous != null && previous.appliedValue == current ? previous.nativeValue : current;
    }
}
