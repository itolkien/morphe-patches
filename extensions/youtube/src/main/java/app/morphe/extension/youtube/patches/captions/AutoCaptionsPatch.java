/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.SELECTION_REASON_TRACKS_LOADED;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.shared.VideoState;

@SuppressWarnings("unused")
public class AutoCaptionsPatch {

    /**
     * Player view of the regular player or the Shorts player.
     */
    public interface CaptionHost {
        // Methods are added during patching.
        boolean patch_isShortsCaptionHost();
    }

    /** A zero-initialized deadline on the native controller (21.30+). */
    public interface CaptionStartup {
        long patch_getCaptionStartupDeadline();
        void patch_setCaptionStartupDeadline(long deadline);
    }

    /**
     * Playback session of a player.
     */
    public interface CaptionSession {
        // Methods are added during patching.

        /**
         * @return The player of this session, or null if the session has none or several.
         */
        @Nullable
        VideoInformation.PlaybackController patch_getCaptionPlayer();
    }

    /**
     * Player that a subtitle manager belongs to.
     */
    enum CaptionScope {
        /** The manager has no session, or it is not the current session of its player. */
        NOT_OWNED,
        /** The player view of the session is not attached to a regular or Shorts player. */
        UNKNOWN,
        REGULAR,
        SHORTS;

        boolean isKnown() {
            return this == REGULAR || this == SHORTS;
        }
    }

    private static final long STARTUP_GRACE_MS = 150;
    private static final AtomicLong legacyCaptionGuardUntil = new AtomicLong(Long.MAX_VALUE);

    private static boolean shortsInFront() {
        return VideoInformation.isShortsPlayerInFront()
                && PlayerType.getCurrent() != PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE;
    }

    private static AutoCaptionsStyle style(boolean shorts) {
        AutoCaptionsStyle regular = Settings.AUTO_CAPTIONS_STYLE.get();
        return shorts ? Settings.SHORTS_AUTO_CAPTIONS_STYLE.get().resolve(regular) : regular;
    }

    private static AutoCaptionsStyle selectionStyle(SubtitleManagerInterface manager, AutoCaptionsStyle mode) {
        if (!mode.followsVolume() || !hasCaptionScope(manager)) return mode;
        Utils.runOnMainThreadNowOrLater(VolumeListener::refresh);
        return VolumeListener.read(mode);
    }

    // A Short can install its catalog before its player has a published video ID.
    // Retry the pending decision once ownership can be verified, even without a PLAYING event.
    static void onCaptionVideoId() {
        if (CaptionsActive.captions() && VersionCheckPatch.IS_21_30_OR_GREATER
                && VideoInformation.isShortsPlayerInFront() && style(true).followsVolume()) {
            Utils.runOnMainThread(VolumeListener::update);
        }
    }

    @Nullable private static volatile AudioManager audio;

    /** Called on the main thread after both modes are saved. Keep unused observers lazy. */
    public static void onVisibilitySettingsChanged() {
        if (!CaptionsActive.captions() || !VersionCheckPatch.IS_21_30_OR_GREATER) return;
        if (audio == null && !shouldFollowVolume()) return;
        VolumeListener.playerChanged();
        // Settings can detach the Watch host. The next layout must read the live volume again.
        if (audio != null && VolumeListener.last == AutoCaptionsStyle.DEFAULT) {
            pendingLayout = VolumeListener.read(style(VideoInformation.isShortsPlayerInFront()));
        }
    }

    private static AutoCaptionsStyle pendingLayout = AutoCaptionsStyle.DEFAULT;

    static void onCaptionLayout(ViewGroup viewport) {
        if (pendingLayout == AutoCaptionsStyle.DEFAULT || !viewport.isAttachedToWindow()) return;
        // An empty presenter can enable captions, but clearing it before YouTube restores
        // its rows leaves the old subtitles running with no selected track.
        if (pendingLayout == AutoCaptionsStyle.BOTH_DISABLED && viewport.getChildCount() == 0) return;
        pendingLayout = AutoCaptionsStyle.DEFAULT;
        Utils.runOnMainThread(VolumeListener::update);
    }

    private static boolean shouldFollowVolume() {
        final boolean shorts = VideoInformation.isShortsPlayerInFront();
        return (shorts || !PlayerType.getCurrent().isNoneOrHidden()) && style(shorts).followsVolume();
    }

    // A background Watch player can survive a Short without a new track selection.
    // Reconcile on return even if the last volume event belonged to another player.
    private static final class VolumeListener extends BroadcastReceiver {
        private static final VolumeListener listener = new VolumeListener();
        // Suppress repeated broadcasts (e.g. 7 to 8). A player transition always rechecks visibility.
        private static AutoCaptionsStyle last = AutoCaptionsStyle.DEFAULT;

        static {
            PlayerType.getOnChange().addObserver(ignored -> Utils.runOnMainThread(VolumeListener::playerChanged));
            ShortsPlayerState.getOnChange().addObserver(ignored -> Utils.runOnMainThread(VolumeListener::playerChanged));
            VideoState.getOnChange().addObserver(state -> {
                if (state == VideoState.PLAYING && audio != null) Utils.runOnMainThread(VolumeListener::update);
            });
        }

        private static AutoCaptionsStyle read(AutoCaptionsStyle mode) {
            var service = audio;
            if (service == null) return AutoCaptionsStyle.DEFAULT;
            try {
                var current = mode.forMediaVolume(service.getStreamVolume(AudioManager.STREAM_MUSIC),
                        service.isStreamMute(AudioManager.STREAM_MUSIC));
                if (current != AutoCaptionsStyle.DEFAULT) return current;
            } catch (RuntimeException ex) {
                Logger.printException(() -> "Could not read media volume", ex);
            }
            // Native selection can change while the volume is unknown.
            Utils.runOnMainThreadNowOrLater(() -> last = AutoCaptionsStyle.DEFAULT);
            return AutoCaptionsStyle.DEFAULT;
        }

        private static void refresh() {
            final boolean active = shouldFollowVolume();
            if (active == (audio != null)) return;
            var context = Utils.getContext();
            try {
                if (!active) {
                    context.unregisterReceiver(listener);
                    audio = null;
                    last = AutoCaptionsStyle.DEFAULT;
                    return;
                }
                var service = context.getSystemService(AudioManager.class);
                if (service == null) return;
                var filter = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
                filter.addAction("android.media.STREAM_MUTE_CHANGED_ACTION");
                context.registerReceiver(listener, filter);
                audio = service;
            } catch (RuntimeException ex) {
                Logger.printException(() -> "Could not observe media volume", ex);
            }
        }

        private static void playerChanged() {
            pendingLayout = AutoCaptionsStyle.DEFAULT;
            last = AutoCaptionsStyle.DEFAULT;
            refresh();
            update();
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            update();
        }

        private static void update() {
            try {
                final boolean shorts = VideoInformation.isShortsPlayerInFront();
                var mode = style(shorts);
                if (!mode.followsVolume()) return;
                var current = read(mode);
                if (current == AutoCaptionsStyle.DEFAULT || current == last) return;
                // A returning miniplayer can reattach old rows after a clear. Defer the first
                // decision until it resumes or expands, even if a volume broadcast arrives first.
                if (last == AutoCaptionsStyle.DEFAULT && PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED
                        && !shorts && VideoState.getCurrent() == VideoState.PAUSED) return;
                var manager = PreferredCaptionLanguagePatch.foregroundManager();
                if (manager == null || captionScope(manager) != (shorts ? CaptionScope.SHORTS : CaptionScope.REGULAR)) return;
                selectForVolume(manager, current == AutoCaptionsStyle.BOTH_ENABLED);
                pendingLayout = AutoCaptionsStyle.DEFAULT;
                last = current;
            } catch (RuntimeException ex) {
                Logger.printException(() -> "Could not apply caption volume change", ex);
            }
        }
    }

    /** Only ordinary automatic captions follow the volume. */
    static void selectForVolume(SubtitleManagerInterface manager, boolean show) {
        if (PreferredCaptionLanguagePatch.manualVisibility(manager) != ManualVisibility.UNSET) return;
        var track = manager.patch_getSelectedCaptionTrack();
        final boolean showing = PreferredCaptionLanguagePatch.canDisplayTrack(track) && !track.patch_isForcedCaption();
        if (showing == show) return;
        CaptionTracks.onSelectionCleared(manager);
        manager.patch_dispatchAutomatic(null, SELECTION_REASON_TRACKS_LOADED);
    }

    /**
     * The player scope is hooked in 21.30+, together with the known caption languages.
     */
    private static boolean hasCaptionScope(SubtitleManagerInterface manager) {
        return manager instanceof KnownCaptionLanguages.Dispatcher;
    }

    @Nullable
    private static VideoInformation.PlaybackController captionPlayer(SubtitleManagerInterface manager) {
        Object nativeSession = manager.patch_getCaptionNativeSession();
        if (!(nativeSession instanceof CaptionSession session)) return null;
        VideoInformation.PlaybackController controller = session.patch_getCaptionPlayer();
        return ownsSession(controller, nativeSession) ? controller : null;
    }

    static boolean ownsSession(@Nullable VideoInformation.PlaybackController controller, Object session) {
        try {
            return controller != null && controller.patch_getCaptionSession() == session;
        } catch (NullPointerException ex) {
            // The current session getter of the player fails while the player is released.
            Logger.printDebug(() -> "Player has no current caption session", ex);
            return false;
        }
    }

    static CaptionScope captionScope(SubtitleManagerInterface manager) {
        if (!hasCaptionScope(manager)) return shortsInFront() ? CaptionScope.SHORTS : CaptionScope.REGULAR;
        return captionScope(captionPlayer(manager));
    }

    private static CaptionScope captionScope(@Nullable VideoInformation.PlaybackController controller) {
        if (controller == null) return CaptionScope.NOT_OWNED;
        CaptionScope scope = CaptionScope.UNKNOWN;
        for (View view = controller.patch_getCaptionHostView(); view != null; view = ViewParents.parentOf(view)) {
            if (view instanceof CaptionHost host) {
                // A Shorts player view can contain a reused regular player view.
                if (host.patch_isShortsCaptionHost()) return CaptionScope.SHORTS;
                scope = CaptionScope.REGULAR;
            }
        }
        return scope;
    }

    /**
     * Injection point.
     * Called before the playback session patch restores the caption visibility of a saved session.
     *
     * @param nativeEnabled If YouTube selects a caption track when the video loads.
     */
    public static boolean enableCaptionsOnLoad(boolean nativeEnabled, SubtitleManagerInterface manager) {
        if (!CaptionsActive.captions()) return nativeEnabled;
        try {
            CaptionScope scope = captionScope(manager);
            if (!scope.isKnown()) return nativeEnabled;
            return PreferredCaptionLanguagePatch.manualVisibility(manager)
                    .enableDefaultSelection(selectionStyle(manager, style(scope == CaptionScope.SHORTS)), nativeEnabled);
        } catch (Exception ex) {
            Logger.printException(() -> "enableCaptionsOnLoad failure", ex);
            return nativeEnabled;
        }
    }

    static boolean shouldRestoreCaptionTrack(int reason, SubtitleManagerInterface manager) {
        // Reason 0 also clears native state. Only restore at an actual track load.
        return reason == SELECTION_REASON_TRACKS_LOADED && enableCaptionsOnLoad(false, manager);
    }

    /**
     * Injection point for hosts before 21.30.
     * Their dispatchers expose the manager but no player view.
     */
    public static boolean disableAutoCaptions(SubtitleManagerInterface manager, int reason, boolean original) {
        if (!CaptionsActive.captions()) return original;
        try {
            return disableAutoCaptions(original, reason, style(shortsInFront()),
                    PreferredCaptionLanguagePatch.manualVisibility(manager),
                    SystemClock.uptimeMillis() < legacyCaptionGuardUntil.get());
        } catch (RuntimeException ex) {
            Logger.printException(() -> "disableAutoCaptions failure", ex);
            return original;
        }
    }

    private static boolean disableAutoCaptions(boolean original, int reason, AutoCaptionsStyle style,
                                               ManualVisibility memory, boolean startup) {
        final boolean automaticSelection = reason == SELECTION_REASON_TRACKS_LOADED || startup;
        boolean disabled = memory.disableCaptionsForReason(style, original, automaticSelection, reason);
        if (CaptionPlaybackTrace.enabled()) {
            CaptionPlaybackTrace.ccDecision("cc-auto", style + " memory=" + memory
                    + " automatic=" + automaticSelection + " reason=" + reason, original, disabled);
        }
        return disabled;
    }

    /** Applies the optional known-language rule after the existing CC visibility policy. */
    public static boolean disableAutoCaptionsForTrack(KnownCaptionLanguages.Dispatcher dispatcher,
            KnownCaptionLanguages.Event event, PreferredCaptionLanguagePatch.CaptionTrackInterface track,
            boolean original, boolean forced) {
        boolean disabled = original;
        try {
            final int reason = event.patch_captionSelectionReason();
            if (!(dispatcher instanceof SubtitleManagerInterface manager)) return original;
            VideoInformation.PlaybackController controller = captionPlayer(manager);
            if (controller == null || KnownCaptionLanguages.selectionNonce(event.patch_captionPlaybackNonce(),
                    dispatcher.patch_captionPlaybackNonce()) == null) return original;
            CaptionScope scope = captionScope(controller);
            if (!scope.isKnown()) return original;
            final boolean shorts = KnownCaptionLanguages.selectionUsesShorts(dispatcher, event, scope == CaptionScope.SHORTS);
            ManualVisibility memory = PreferredCaptionLanguagePatch.manualVisibility(manager);
            final boolean startup = controller instanceof CaptionStartup player && inStartup(player, SystemClock.uptimeMillis());
            var mode = style(shorts);
            var effective = selectionStyle(manager, mode);
            disabled = disableAutoCaptions(original, reason, effective, memory, startup);
            // Like native mute selections, captions requested for silence must survive known audio.
            final boolean showWhenMuted = mode == AutoCaptionsStyle.WITHOUT_VOLUME_ONLY
                    && effective == AutoCaptionsStyle.BOTH_ENABLED;
            return KnownCaptionLanguages.filter(disabled, dispatcher, event, track, forced || showWhenMuted,
                    reason, shorts, memory);
        } catch (Exception ex) {
            Logger.printException(() -> "disableAutoCaptionsForTrack failure", ex);
            return disabled;
        }
    }

    /**
     * Injection point.
     * <p>
     * If no caption track is selected, YouTube still shows the caption track that the video marks as forced.
     *
     * @param manager        Subtitle manager that selects the track, used to find the player mode.
     * @param hasForcedTrack If the audio track of the video has a forced caption track.
     * @return If the forced caption track is shown.
     */
    public static boolean showForcedCaptions(SubtitleManagerInterface manager, boolean hasForcedTrack) {
        if (!CaptionsActive.captions()) return hasForcedTrack;
        if (!hasForcedTrack) return false;
        try {
            CaptionScope scope = captionScope(manager);
            if (!scope.isKnown()) return true;
            AutoCaptionsStyle style = style(scope == CaptionScope.SHORTS);
            final boolean shown = style.allowsForcedCaptions();
            if (CaptionPlaybackTrace.enabled()) {
                CaptionPlaybackTrace.ccDecision("cc-forced", style.name(), true, shown);
            }
            return shown;
        } catch (RuntimeException ex) {
            Logger.printException(() -> "showForcedCaptions failure", ex);
            return true;
        }
    }

    /** This flag controls the Watch mute listener. Shorts has its own subscription. */
    public static boolean enableMuteListener(boolean original) {
        if (!CaptionsActive.captions()) return original;
        try {
            // Watch constructs its listener before we know whether the volume can be read.
            var mode = style(false);
            return mode.followsVolume() ? original : mode.disableMuteAutoCaptions(original);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "enableMuteListener failure", ex);
            return original;
        }
    }

    /** Injection point before the native mute selection, including the unmute clear on Shorts. */
    public static boolean ignoreMuteSelection(KnownCaptionLanguages.Dispatcher dispatcher, int reason) {
        if (!CaptionsActive.captions() || reason != CaptionVisibility.SELECTION_REASON_MUTE
                || !(dispatcher instanceof SubtitleManagerInterface manager)) return false;
        try {
            CaptionScope scope = captionScope(manager);
            if (!scope.isKnown()) return false;
            var mode = style(scope == CaptionScope.SHORTS);
            if (mode.followsVolume()) {
                // Supersede the native event only when Morphe can make the decision.
                mode = VolumeListener.read(mode) == AutoCaptionsStyle.DEFAULT
                        ? AutoCaptionsStyle.DEFAULT : AutoCaptionsStyle.BOTH_DISABLED;
            }
            return !PreferredCaptionLanguagePatch.manualVisibility(manager).useMuteAutoCaptions(mode, true);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "ignoreMuteSelection failure", ex);
            return false;
        }
    }

    /** Hosts before 21.30 lack a verified controller-scoped dispatch. */
    public static boolean disableMuteAutoCaptions(boolean original) {
        if (!CaptionsActive.captions()) return original;
        return style(shortsInFront()).disableMuteAutoCaptions(original);
    }

    /**
     * Injection point.
     * Called before {@link #disableAutoCaptions(SubtitleManagerInterface, int, boolean)}.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredPlayerController) {
        if (!CaptionsActive.captions()) return;
        legacyCaptionGuardUntil.set(Long.MAX_VALUE);
    }

    /**
     * Injection point.
     * Called after {@link #disableAutoCaptions(SubtitleManagerInterface, int, boolean)}.
     */
    public static void videoInformationLoaded() {
        if (!CaptionsActive.captions()) return;
        // Repeated loaded events must not re-lock a video after its initial guard expired.
        legacyCaptionGuardUntil.compareAndSet(Long.MAX_VALUE, SystemClock.uptimeMillis() + STARTUP_GRACE_MS);
    }

    /** Injection point for the native ready callback that supplies its controller (21.30+). */
    public static synchronized void videoInformationLoaded(@Nullable Object controller) {
        if (!CaptionsActive.captions()) return;
        if (controller instanceof CaptionStartup player && player.patch_getCaptionStartupDeadline() == 0) {
            player.patch_setCaptionStartupDeadline(SystemClock.uptimeMillis() + STARTUP_GRACE_MS);
        }
    }

    static boolean inStartup(CaptionStartup player, long uptime) {
        final long deadline = player.patch_getCaptionStartupDeadline();
        return deadline == 0 || uptime < deadline;
    }
}
