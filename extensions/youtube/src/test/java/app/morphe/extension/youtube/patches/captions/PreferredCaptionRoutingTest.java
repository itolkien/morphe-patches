/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.restoreRememberedTrackForEvent;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.youtube.patches.captions.CaptionFixtures.LanguageTrack;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;

/** Saved language order, direct track selection and translation fallback. */
public class PreferredCaptionRoutingTest {
    private record Catalog(List<CaptionTrackInterface> direct, List<CaptionTrackInterface> all,
                           List<CaptionTrackInterface> translations, CaptionTrackInterface source,
                           CaptionTrackInterface audio) implements SubtitleManagerInterface {
        Catalog(List<CaptionTrackInterface> direct, CaptionTrackInterface source, CaptionTrackInterface audio) {
            this(direct, direct, List.of(), source, audio);
        }

        @Override public Object patch_getCaptionCatalogIdentity() { return direct; }
        @Override public List<CaptionTrackInterface> patch_getDirectCaptionTracks() { return direct; }
        @Override public List<CaptionTrackInterface> patch_getAllCaptionTracks() { return all; }
        @Override public List<CaptionTrackInterface> patch_getAutoTranslateCaptionTracks() { return translations; }
        @Override public CaptionTrackInterface patch_getCaptionTranslationSource() { return source; }
        @Override public CaptionTrackInterface patch_getCurrentAudioCaptionSource() { return audio; }
    }

    /** No direct tracks, so a missing translation cannot be created from a source track. */
    private static CaptionTrackInterface find(List<CaptionTrackInterface> translated, String target) {
        return PreferredCaptionLanguagePatch.findAutoTranslatedTrack(
                List.of(), translated, null, target, Locale.ENGLISH);
    }

    @Test public void firstDisplayableTrackSkipsOffAndAutoTranslateOptions() {
        LanguageTrack off = new LanguageTrack(PreferredCaptionLanguagePatch.DISABLE_OPTION, "-");
        LanguageTrack translate = new LanguageTrack(PreferredCaptionLanguagePatch.AUTO_TRANSLATE_OPTION, "");
        LanguageTrack english = new LanguageTrack("en", ".en");
        assertSame(english, PreferredCaptionLanguagePatch.firstDisplayableTrack(List.of(off, translate, english)));
        assertNull(PreferredCaptionLanguagePatch.firstDisplayableTrack(List.of(off, translate)));
        assertNull(PreferredCaptionLanguagePatch.firstDisplayableTrack(null));
    }

    private enum SelectType { PREFERRED_TRACK }

    @Test public void nativeClearAndMenuSelectionNeverRestoreTheDefaultTrack() {
        var english = new LanguageTrack("en", ".en");
        var german = new LanguageTrack("de", ".de");
        var manager = new Catalog(List.of(english, german), english, english);
        var updated = new AtomicBoolean();
        Runnable listener = () -> updated.set(true);
        CaptionTracks.observeControls(listener, true);
        try {
            assertNull(restoreRememberedTrackForEvent(null, null, () -> 0));
            assertSame(german, restoreRememberedTrackForEvent(null, german, () -> 1));
            assertFalse(updated.get());

            for (int reason : new int[]{0, 1}) {
                updated.set(false);
                assertNull(restoreRememberedTrackForEvent(manager, null, () -> reason));
                assertTrue("No control update for clear reason " + reason, updated.get());
            }
            var choice = restoreRememberedTrackForEvent(manager, german, () -> 1);
            assertSame(german, choice);
            assertSame(german, PreferredCaptionLanguagePatch.onSetSubtitleTrack(
                    manager, choice, SelectType.PREFERRED_TRACK, 1));
        } finally {
            CaptionTracks.observeControls(listener, false);
        }
    }

    @Test public void priorityListUsesDirectTracksInOrderAndKeepsVariantIdentity() {
        List<String> targets = CaptionLanguage.orderedTargets(Locale.CANADA_FRENCH, List.of("tr", "default", "fr"));
        assertEquals(List.of("tr", "fr-ca", "fr"), targets);
        LanguageTrack generic = new LanguageTrack("fr", ".fr");
        LanguageTrack canadian = new LanguageTrack("fr-CA", "a.fr-CA");
        LanguageTrack turkish = new LanguageTrack("tr", ".tr");
        assertSame(turkish, PreferredCaptionLanguagePatch.findOrderedTrack(targets,
                code -> PreferredCaptionLanguagePatch.findBestLanguageTrack(
                        List.of(generic, canadian, turkish), code, true), code -> null));
        assertSame(canadian, PreferredCaptionLanguagePatch.findOrderedTrack(targets,
                code -> PreferredCaptionLanguagePatch.findBestLanguageTrack(
                        List.of(generic, canadian), code, true), code -> null));
        var translated = new LanguageTrack("tr", "ta.en.tr");
        assertSame(translated, PreferredCaptionLanguagePatch.findOrderedTrack(targets,
                code -> null, code -> code.equals("tr") ? translated : null));
        assertEquals(List.of("he"), CaptionLanguage.orderedTargets(Locale.ENGLISH, List.of("iw", "he", "off")));
        assertEquals(List.of(), CaptionLanguage.orderedTargets(Locale.ENGLISH,
                CaptionLanguage.legacyChoices(true, "off", "fr", "tr")));
    }

    @Test public void dualPrioritizesExistingTracksOverTranslation() {
        for (boolean asr : List.of(false, true)) {
            String url = "https://www.youtube.com/api/timedtext?v=8mAITcNt710&lang=en"
                    + (asr ? "&kind=asr" : "");
            var direct = new CaptionFixtures.Track("en", asr ? "a.en" : ".en", url);
            var translated = new CaptionFixtures.Track("it", "t" + direct.vss() + ".it", url + "&tlang=it");
            var manager = new Catalog(List.of(direct), List.of(direct, translated), List.of(translated), direct, direct);
            var outputs = new java.util.ArrayList<String>();
            assertSame(direct, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it", "en"), Locale.ENGLISH, (source, output) -> {
                        assertSame(direct, source);
                        outputs.add(output);
                        return true;
                    }));
            assertEquals(List.of("en"), outputs);
            // Provider availability must not change direct track priority.
            assertSame(direct, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it", "en"), Locale.ENGLISH, (source, output) -> false));
            // Without a preferred direct track, translation remains available.
            outputs.clear();
            assertSame(direct, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it"), Locale.ENGLISH, (source, output) -> {
                        assertSame(direct, source);
                        outputs.add(output);
                        return true;
                    }));
            assertEquals(List.of("it"), outputs);
            assertSame(translated, PreferredCaptionLanguagePatch.preferredDualTrack(manager, translated,
                    List.of("it"), Locale.ENGLISH, (source, output) -> false));
        }
    }

    @Test public void simplifiedAndTraditionalChineseNeverCrossMatch() {
        LanguageTrack traditional = new LanguageTrack("zh-Hant", "ta.en.zh-Hant");
        LanguageTrack simplified = new LanguageTrack("zh-Hans", "ta.en.zh-Hans");
        assertSame(simplified, find(List.of(traditional, simplified), "zh-Hans"));
        assertSame(traditional, find(List.of(simplified, traditional), "zh-Hant"));
        assertNull(find(List.of(simplified), "zh-Hant"));
    }

    @Test public void translatedTrackRequiresItsOwnSourceEvenWhenAnotherAudioIsSelected() {
        String url = "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&kind=asr&lang=";
        var english = new CaptionFixtures.Track("en", "a.en", url + "en");
        var german = new CaptionFixtures.Track("de", "a.de", url + "de");
        var translated = new CaptionFixtures.Track("fr", "ta.en.fr", english.url() + "&tlang=fr");
        var manager = new Catalog(List.of(english, german), english, german);
        assertSame(english, PreferredCaptionLanguagePatch.blockTranslationSource(manager, translated));
        assertSame(german, PreferredCaptionLanguagePatch.blockTranslationSource(manager, null));
        var missing = new Catalog(List.of(german), german, german);
        assertNull(PreferredCaptionLanguagePatch.blockTranslationSource(missing, translated));
    }

    @Test public void explicitSourceSelectionWinsOverConfiguredOutputLanguage() {
        assertEquals("de", CaptionTracks.Delivery.target("de", "tr", true, Locale.ENGLISH));
        assertEquals("tr", CaptionTracks.Delivery.target("en", "tr", false, Locale.ENGLISH));
        assertEquals("en", CaptionTracks.Delivery.target("en", "off", false, Locale.ENGLISH));
        assertEquals("de-DE", CaptionTracks.Delivery.target("en", "default", false, Locale.GERMANY));
    }

    @Test public void lookupPreservesEveryAdvertisedCodeAndCanonicalAlias() {
        for (String code : CaptionLanguage.translationLanguages("")) {
            assertEquals(code, CaptionLanguage.translationLanguage(code));
            assertEquals(code, CaptionLanguage.translationLanguage(CaptionLanguage.getLanguageKey(code)));
        }
        assertNull(CaptionLanguage.translationLanguage("yue"));
        assertNull(CaptionLanguage.translationLanguage("zh"));
        assertEquals("zh-Hant", CaptionLanguage.translationLanguage("zh-TW"));
        assertEquals("iw", CaptionLanguage.translationLanguage("he-IL"));
    }

    @Test public void appOnlyExtensionsDoNotChangeLanguageIdentity() {
        var locale = Locale.forLanguageTag("zh-TW-u-nu-hanidec");
        assertEquals("zh-hant", CaptionLanguage.secondaryTranslationTarget("default", locale));
        assertEquals(List.of("zh-tw"),
                CaptionLanguage.orderedTargets(locale, List.of("default")));
    }

    @Test
    public void savedOrderCanBeEmptyAndPreservesRegionalVariantsAndOriginalLanguage() {
        assertEquals(List.of(), CaptionLanguage.parseOrder(""));
        assertEquals(List.of("en-us", "video", "en-gb"), CaptionLanguage.parseOrder("en-US,video,en-GB"));
        assertEquals(List.of("en", "tr"), CaptionLanguage.parseOrder("en,EN,tr"));
        assertEquals(List.of("tr-tr", "video", "en-us"), CaptionLanguage.orderedTargets(
                Locale.forLanguageTag("tr-TR"), List.of("default", "video", "en-us")));
    }

    @Test public void existingKeysSelectExactlyOneEntryIncludingLegacyAliases() {
        for (String wire : CaptionLanguage.translationLanguages("")) {
            String saved = CaptionLanguage.normalizeLanguageCode(wire);
            var menu = CaptionLanguage.pickerValues(List.of(saved));
            assertTrue(wire, menu.contains(saved));
            assertEquals(wire, 1, menu.stream().map(CaptionLanguage::normalizeLanguageCode).filter(saved::equals).count());
            if (!wire.equals(saved)) assertTrue(wire, CaptionLanguage.pickerValues(List.of(wire)).contains(wire));
        }
    }
}
