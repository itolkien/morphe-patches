/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.OFF;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.ON;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.UNSET;
import static app.morphe.extension.youtube.patches.captions.KnownCaptionLanguages.confirmedTrack;
import static app.morphe.extension.youtube.patches.captions.KnownCaptionLanguages.matches;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.captions.CaptionFixtures.Track;

public class CaptionAudioLanguageTest {
    private static final String EXAMPLE_VIDEO = "L0ViytO-560";

    private record AudioModel(int itag, String tags, long modified, String track)
            implements KnownCaptionLanguages.AudioModel {
        @Override public String patch_captionAudioTrackId() { return track; }
    }

    @Test
    public void respectsForcedCaptionsAndRememberedVisibilityOnDubChanges() {
        assertTrue(KnownCaptionLanguages.eligible(false, false, 2, UNSET));
        assertTrue(KnownCaptionLanguages.eligible(false, false, 0, UNSET));
        assertFalse(KnownCaptionLanguages.eligible(false, false, 1, UNSET));
        assertFalse(KnownCaptionLanguages.eligible(false, false, 5, UNSET));
        assertTrue(KnownCaptionLanguages.eligible(false, false, 2, ON));
        assertFalse(KnownCaptionLanguages.eligible(false, false, 2, OFF));
        assertFalse(KnownCaptionLanguages.eligible(true, false, 2, UNSET));
        assertFalse(KnownCaptionLanguages.eligible(false, true, 2, UNSET));
    }

    @Test
    public void confirmedSabrAudioDrivesTheTurkishEnglishTurkishDecision() {
        var turkish = new AudioModel(140, "turkish", 25, "tr.4");
        var english = new AudioModel(140, "english", 26, "en.0");
        var catalog = List.of(turkish, english);
        var trFormat = dubAudio("tr.4");
        var enFormat = dubAudio("en.0");

        assertFalse(disabledForDub(confirmedTrack(null, trFormat, null), UNSET, 2, false));
        var confirmed = confirmedTrack(null, trFormat, acceptedAudio(turkish, catalog));
        assertEquals(trFormat, confirmed);
        assertTrue(disabledForDub(confirmed, UNSET, 2, false));

        confirmed = confirmedTrack(confirmed, enFormat, acceptedAudio(turkish, catalog));
        assertEquals(trFormat, confirmed); // The new format arrived before the English write.
        assertTrue(disabledForDub(confirmed, UNSET, 2, false));
        var written = acceptedAudio(english, catalog);
        confirmed = confirmedTrack(confirmed, enFormat, written);
        assertEquals(enFormat, confirmed);
        assertFalse(disabledForDub(confirmed, UNSET, 2, false));

        written = acceptedAudio(turkish, catalog); // The Turkish write arrives first on the way back.
        confirmed = confirmedTrack(confirmed, enFormat, written);
        assertNull(confirmed);
        assertFalse(disabledForDub(confirmed, UNSET, 2, false));
        confirmed = confirmedTrack(confirmed, trFormat, written);
        assertEquals(trFormat, confirmed);
        assertTrue(disabledForDub(confirmed, UNSET, 2, false));

        var conflict = new AudioModel(140, "turkish", 25, "en.0");
        var unresolved = acceptedAudio(turkish, List.of(turkish, conflict));
        assertNull(unresolved.track());
        confirmed = confirmedTrack(confirmed, trFormat, unresolved);
        assertNull(confirmed);
        assertFalse(disabledForDub(confirmed, UNSET, 2, false));
        assertTrue(disabledForDub(confirmed, UNSET, 2, true)); // Unknown preserves the native baseline.
    }

    @Test
    public void rememberedOnAllowsFilteringButManualEventsAndOffRemainRespected() {
        var turkish = dubAudio("tr.4");
        var english = dubAudio("en.0");
        KnownCaptionLanguages.Audio confirmed = null;
        for (var selected : List.of(turkish, english, turkish)) {
            confirmed = confirmedTrack(confirmed, selected, selected);
            assertEquals(selected, confirmed);
            assertEquals(selected == turkish, disabledForDub(confirmed, ON, 2, true));
            assertTrue(disabledForDub(confirmed, OFF, 2, false));
        }
        assertFalse(disabledForDub(confirmed, OFF, 1, false)); // CC button turns it on.
        assertTrue(disabledForDub(confirmed, ON, 1, true)); // CC button turns it off.
        assertFalse(disabledForDub(new KnownCaptionLanguages.Audio("old", confirmed.video(), "tr.4"),
                UNSET, 2, false));
    }

    private static KnownCaptionLanguages.Audio dubAudio(String track) {
        return new KnownCaptionLanguages.Audio("current", EXAMPLE_VIDEO, track);
    }

    private static KnownCaptionLanguages.Audio acceptedAudio(AudioModel written, List<AudioModel> catalog) {
        return dubAudio(KnownCaptionLanguages.resolveSabrAudioTrack(
                candidate -> candidate instanceof AudioModel model && model.itag == written.itag
                        && model.tags.equals(written.tags) && model.modified == written.modified, catalog));
    }

    private static boolean disabledForDub(KnownCaptionLanguages.Audio audio,
            CaptionVisibility.ManualVisibility memory, int reason, boolean nativeDisabled) {
        boolean baseline = memory.disableCaptionsForReason(
                CaptionVisibility.AutoCaptionsStyle.DEFAULT, nativeDisabled, reason == 2, reason);
        return KnownCaptionLanguages.eligible(baseline, false, reason, memory)
                ? matches(audio, "current", EXAMPLE_VIDEO, "tr", null) : baseline;
    }

    @Test
    public void knownAudioMatchesCanonicalAliasesAndScriptWithoutConfusingRegions() {
        for (String[] pair : new String[][]{{"iw-IL.3", "he"}, {"in-ID.4", "id"}, {"ji.4", "yi"}}) {
            String id = KnownCaptionLanguages.observedTrackId(pair[0]);
            assertEquals(pair[0].toLowerCase(java.util.Locale.ROOT), id);
            assertTrue(matches(new KnownCaptionLanguages.Audio("cpn", "video", id), "cpn", "video", pair[1], null));
        }
        assertNull(KnownCaptionLanguages.observedTrackId("iw-IL-!.3"));
        assertNull(KnownCaptionLanguages.observedTrackId("iw-IL.3x"));
        assertNull(confirmedTrack(null, new KnownCaptionLanguages.Audio("cpn", "video", "iw-il.3"),
                new KnownCaptionLanguages.Audio("cpn", "video", "he-il.3")));
        assertTrue(matches(new KnownCaptionLanguages.Audio("cpn", "video", "zh-tw.3"),
                "cpn", "video", "zh-Hant", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("cpn", "video", "zh-cn.3"),
                "cpn", "video", "zh-Hant", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("cpn", "video", "zh-hk.3"),
                "cpn", "video", "zh-TW", null));
        assertFalse(matches(new KnownCaptionLanguages.Audio("old", "video", "zh-tw.3"),
                "cpn", "video", "zh-Hant", null));
    }

    private static PreferredCaptionLanguagePatch.SubtitleManagerInterface audioManager(String tag) {
        var type = PreferredCaptionLanguagePatch.SubtitleManagerInterface.class;
        var asr = new Track(tag, "a." + tag,
                "https://www.youtube.com/api/timedtext?v=" + EXAMPLE_VIDEO + "&lang=" + tag + "&kind=asr");
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "patch_hasSingleUnlabelledCaptionAudio" -> true;
                    case "patch_getDirectCaptionTracks" -> List.of(asr);
                    default -> throw new AssertionError(method);
                }));
    }

    @Test public void associatedAsrIsSecondaryOnlyAndCannotOverrideAudioEvidence() {
        var manager = audioManager("en");
        var noTrackIds = CaptionOriginalLanguage.fromFormats(List.of(new Format(null, false)));
        var dubbed = CaptionOriginalLanguage.fromFormats(List.of(new Format(null, true)));
        var original = CaptionOriginalLanguage.fromFormats(List.of(new Format("fr.4", false)));
        try {
            assertFalse(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, noTrackIds);
            assertTrue(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            assertEquals("de", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, audioManager("de")));
            assertNull(CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, null));
            assertNull(CaptionOriginalLanguage.forVideo(EXAMPLE_VIDEO));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            assertFalse(CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, noTrackIds));
            assertEquals("en", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            assertEquals("en", CaptionTracks.originalSecondaryTarget("en", "en", "tr", false));
            assertNull(CaptionTracks.originalSecondaryTarget("en", "de", "tr", false));
            var shared = CaptionTracks.originalSecondaryTarget("en", "en", "en", false);
            var delivery = new CaptionTracks.Delivery("en", shared, true, null, null, null);
            assertTrue(delivery.sharedTarget());
            assertNull(delivery.companion());
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, dubbed);
            assertFalse(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            assertNull(CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, original);
            assertFalse(CaptionOriginalLanguage.Catalog.allowsAssociatedAsr(EXAMPLE_VIDEO));
            assertEquals("fr", CaptionOriginalLanguage.forSecondaryCaption(EXAMPLE_VIDEO, manager));
        } finally {
            CaptionOriginalLanguage.Catalog.record(EXAMPLE_VIDEO, null);
        }
    }

    private record Format(String id, boolean dubbed) implements CaptionOriginalLanguage.Format {
        @Override public String patch_getCaptionAudioTrackId() { return id; }
        @Override public boolean patch_isCaptionAudioAutoDubbed() { return dubbed; }
    }
}
