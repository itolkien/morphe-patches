/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3754
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import androidx.annotation.NonNull;

import org.junit.Test;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.CaptionTrackInterface;

public class AutoTranslateCaptionsPatchTest {
    private static final String URL = "https://www.youtube.com/api/timedtext?v=video&lang=en&sig=a%2Bb";

    private record Track(String code, String url, String vss, String label) implements CaptionTrackInterface {
        Track(String code, String label) {
            this(code, URL + "&tlang=" + code, "ta.en." + code, label);
        }

        @Override public String patch_getLanguageCode() { return code; }
        @Override public String patch_getVssId() { return vss; }
        @Override public String patch_getUrl() { return url; }

        @Override
        public CaptionTrackInterface patch_copyTranslation(String code, String url, String vss, CharSequence label) {
            return new Track(code, url, vss, label.toString());
        }

        @NonNull
        @Override
        public String toString() {
            return label;
        }
    }

    private static List<CaptionTrackInterface> add(List<CaptionTrackInterface> tracks, Locale locale) {
        return AutoTranslateCaptionsPatch.addTranslationLanguages(tracks, null, locale, " · Additional translation");
    }

    private static CaptionTrackInterface find(List<CaptionTrackInterface> tracks, String code) {
        return tracks.stream().filter(t -> code.equals(t.patch_getLanguageCode()))
                .findFirst().orElseThrow(AssertionError::new);
    }

    @Test public void favoritesThenRecentsKeepOtherMenuRowsInOrder() {
        Track deutsch = new Track("de", "German");
        Track canadian = new Track("fr-CA", "Canadian French");
        Track french = new Track("fr", "French");
        Track spanish = new Track("es", "Spanish");
        Track japanese = new Track("ja", "Japanese");
        List<CaptionTrackInterface> tracks = List.of(deutsch, canadian, japanese, spanish, french);
        assertEquals(List.of(french, spanish, japanese, deutsch, canadian),
                AutoTranslateCaptionsPatch.prioritize(tracks, List.of("fr", "es", "off"), "es,ja"));
        assertSame(tracks, AutoTranslateCaptionsPatch.prioritize(tracks, List.of("off"), "ko"));
        assertEquals(List.of(canadian, deutsch, japanese, spanish, french),
                AutoTranslateCaptionsPatch.prioritize(tracks, List.of("fr-CA"), ""));
    }

    @Test public void recentLanguagesAreBoundedCanonicalAndIgnoreSpecialOptions() {
        assertEquals("he,tr,fr,en,ja", CaptionLanguageChoices.remember("tr,he,fr,en,ja,ko", "iw"));
        assertEquals("pt-pt,pt,fr", CaptionLanguageChoices.remember("pt,fr", "pt-PT"));
        assertEquals("fr", CaptionLanguageChoices.remember("fr", "AUTO_TRANSLATE_CAPTIONS_OPTION"));
    }

    @Test public void mixedSourcesFromTheSameVideoStillExpandWithoutReplacingNativeTargets() {
        for (String video : List.of("bYsvNgA-tEE", "l8Sgq4zw1MY")) {
            String base = "https://www.youtube.com/api/timedtext?v=" + video;
            Track german = new Track("de", base + "&lang=en&kind=asr&sig=x%2By&tlang=de&fmt=srv3#opaque",
                    "ta.en.de", "German");
            String source = video.equals("bYsvNgA-tEE") ? "de" : "tr";
            Track english = new Track("en", base + "&lang=" + source + "&kind=asr&sig=other&tlang=en",
                    "ta." + source + ".en", "English");
            List<CaptionTrackInterface> mixed = List.of(german, english);
            assertSame(mixed, add(mixed, Locale.ENGLISH));
            var selected = new Track("en", base + "&lang=en&kind=asr", "a.en", "Source");
            var result = AutoTranslateCaptionsPatch.addTranslationLanguages(mixed, selected, Locale.ENGLISH, "");
            var reversed = AutoTranslateCaptionsPatch.addTranslationLanguages(
                    List.of(english, german), selected, Locale.ENGLISH, "");
            assertEquals(find(result, "tr").patch_getUrl(), find(reversed, "tr").patch_getUrl());
            assertEquals(156, result.size());
            assertSame(german, find(result, "de"));
            assertSame(english, find(result, "en"));
            assertEquals(base + "&lang=en&kind=asr&sig=x%2By&tlang=tr&fmt=srv3#opaque",
                    find(result, "tr").patch_getUrl());
            assertEquals("ta.en.tr", find(result, "tr").patch_getVssId());
        }
    }

    @Test public void nativeTranslationTargetMustBeUnambiguousAndInTheActualQuery() {
        String base = "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=en&sig=a%2Bb";
        for (String unsafe : List.of(
                base + "&tlang=de&tlang=de",
                base + "&%74lang=de&tlang=de",
                base + "&tlang=de-DE",
                base + "#opaque&tlang=de",
                base + "&tlang=de&tlang=fr",
                base.replace("youtube.com", "youtube.com.evil.test") + "&tlang=de"
        )) {
            List<CaptionTrackInterface> nativeList =
                    List.of(new Track("de", unsafe, "ta.en.de", "German"));
            assertSame(unsafe, nativeList, add(nativeList, Locale.ENGLISH));
        }
        Track valid = new Track("de", base + "&tlang=de&fmt=srv3#opaque", "ta.en.de", "German");
        assertEquals(base + "&tlang=tr&fmt=srv3#opaque",
                find(add(List.of(valid), Locale.ENGLISH), "tr").patch_getUrl());
    }

    @Test public void preferredFallbackWorksWithoutAnAutoTranslateMenuAndReusesExistingTracks() {
        Track source = new Track("ar", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=ar&kind=asr", "a.ar", "Arabic");
        var selected = PreferredCaptionLanguagePatch.findAutoTranslatedTrack(List.of(source), List.of(), null, "bn", Locale.ENGLISH);
        assertEquals("bn", Objects.requireNonNull(selected).patch_getLanguageCode());
        assertEquals("ta.ar.bn", selected.patch_getVssId());
        Track existing = new Track("bn", "Bengali");
        assertSame(existing, PreferredCaptionLanguagePatch.findAutoTranslatedTrack(List.of(source), List.of(existing), null, "bn", Locale.ENGLISH));
        assertEquals("ta.ar.bn", Objects.requireNonNull(PreferredCaptionLanguagePatch.findAutoTranslatedTrack(List.of(source, source), List.of(), null, "bn", Locale.ENGLISH)).patch_getVssId());
    }

    @Test public void mixedVideoAndMalformedSourceListsCannotProduceFallbacks() {
        Track english = new Track("en", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=en", ".en", "English");
        for (Track other : List.of(
                new Track("fr", "https://www.youtube.com/api/timedtext?v=zyxwvutsrqp&lang=fr", ".fr", "French"),
                new Track("fr", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=fr&tlang=de", ".fr", "French"))) {
            List<CaptionTrackInterface> direct = List.of(english, other);
            assertNoImplicitFallback(direct);
            assertNull(AutoTranslateCaptionsPatch.findFallbackSource(direct, english));
        }
    }

    private static void assertNoImplicitFallback(List<CaptionTrackInterface> direct) {
        assertNull(AutoTranslateCaptionsPatch.findFallbackSource(direct, null));
        List<CaptionTrackInterface> empty = List.of();
        assertSame(empty, AutoTranslateCaptionsPatch.restoreTranslationTracks(
                empty, direct, null, Locale.ENGLISH, " · Additional translation"));
        assertNull(PreferredCaptionLanguagePatch.findAutoTranslatedTrack(
                List.copyOf(direct), List.of(), null, "bn", Locale.ENGLISH));
    }

    @Test public void menuAndPreferredFallbackUseTheSameNativeDefaultSource() {
        Track english = new Track("en", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=en", ".en", "English");
        Track french = new Track("fr", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=fr&name=French&sig=x%2By#opaque", ".fr.upload", "French");
        Track nativeDefault = new Track("fr", french.url, french.vss, "Native default");
        List<PreferredCaptionLanguagePatch.CaptionTrackInterface> direct = List.of(english, french);
        assertSame(french, AutoTranslateCaptionsPatch.findFallbackSource(direct, nativeDefault));
        var menu = AutoTranslateCaptionsPatch.restoreTranslationTracks(List.of(), direct, nativeDefault, Locale.ENGLISH, " · Additional translation");
        var selected = PreferredCaptionLanguagePatch.findAutoTranslatedTrack(direct, List.of(), nativeDefault, "bn", Locale.ENGLISH);
        assertEquals("t.fr.upload.bn", Objects.requireNonNull(selected).patch_getVssId());
        assertEquals("https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=fr&name=French&sig=x%2By&tlang=bn#opaque", find(menu, "bn").patch_getUrl());
        assertEquals(find(menu, "bn").patch_getUrl(), ((CaptionTrackInterface) selected).patch_getUrl());
        assertEquals(List.of(english, french), direct);
    }

    @Test public void defaultMustMatchBothSignedUrlAndVssInsideTheCurrentAudioList() {
        Track english = new Track("en", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=en", ".en", "English");
        Track french = new Track("fr", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=fr&sig=x%2By", ".fr.named", "French");
        List<CaptionTrackInterface> direct = List.of(english, french);
        for (Track absentDefault : List.of(
                new Track("fr", french.url + "&name=other", french.vss, "Different URL"),
                new Track("fr", french.url, ".fr.other", "Different VSS"),
                new Track("de", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=de", ".de", "Other audio"))) {
            assertNull(AutoTranslateCaptionsPatch.findFallbackSource(direct, absentDefault));
        }
        assertNull(AutoTranslateCaptionsPatch.findFallbackSource(List.of(french, english), null));
        assertNull(AutoTranslateCaptionsPatch.findFallbackSource(direct, null));
    }

    @Test public void nativeTranslationsStayPreferredOverMultipleSourceSynthesis() {
        assertNull(AutoTranslateCaptionsPatch.restoreTranslationTracks(null, null, null));
        Track english = new Track("en", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=en", ".en", "English");
        Track french = new Track("fr", "https://www.youtube.com/api/timedtext?v=abcdefghijk&lang=fr", ".fr", "French");
        Track bengali = new Track("bn", "Bengali");
        List<CaptionTrackInterface> translations = List.of(bengali);
        assertSame(translations, AutoTranslateCaptionsPatch.restoreTranslationTracks(translations, List.of(english, french), french, Locale.ENGLISH, " · Additional translation"));
        assertSame(bengali, PreferredCaptionLanguagePatch.findAutoTranslatedTrack(List.of(english, french), List.of(bengali), french, "bn", Locale.ENGLISH));
    }

    @Test
    public void automaticAudioVariantsUseTheSourceGrammar() {
        String url = "https://www.youtube.com/api/timedtext?kind=asr&lang=en";
        assertTrue(AutoTranslateCaptionsPatch.isAutomaticCaption("a.en.audio_1", url));
        assertTrue(AutoTranslateCaptionsPatch.isAutomaticCaption("ta.en.audio_1.de", url + "&tlang=de"));
        assertFalse(AutoTranslateCaptionsPatch.isAutomaticCaption("a.en..name", url));
        assertFalse(AutoTranslateCaptionsPatch.isAutomaticCaption("a.tr.audio_1", url));
        assertFalse(AutoTranslateCaptionsPatch.isAutomaticCaption("ta.en.de", url));
    }

    private static final String ASR_URL = "https://www.youtube.com/api/timedtext?v=P6pcTK0wTYA&lang=en&kind=asr&sig=a%2Bb";

    private static String identity(String language, String url, String vss) {
        return AutoTranslateCaptionsPatch.sourceIdentity(new CaptionFixtures.Track(language, vss, url));
    }

    @Test public void mismatchedOrUntrustedSourcesAreRejected() {
        assertNull(identity("de", ASR_URL + "&tlang=fr", "ta.en.fr"));
        assertNull(identity("en", ASR_URL.replace("www.youtube.com", "youtube.com.invalid"), "a.en"));
        assertNull(identity("en", ASR_URL.replace("kind=asr", "kind=manual"), "a.en"));
        assertNull(identity("en", ASR_URL.replace("v=P6pcTK0wTYA", "v=bad"), "a.en"));
    }

    @Test public void sourceIdentityDoesNotCollapseDistinctRegionsScriptsOrAsrVariants() {
        String english = ASR_URL.replace("lang=en", "lang=en-GB");
        assertNotNull(identity("en-GB", english, "a.en-GB"));
        assertNull(identity("en-US", english, "a.en-GB"));
        assertNull(identity("en-GB", english, "a.en-US"));
        String cyrillic = ASR_URL.replace("lang=en", "lang=sr-Cyrl");
        assertNull(identity("sr-Latn", cyrillic, "a.sr-Cyrl"));
        String regular = identity("en", ASR_URL, "a.en");
        String enhanced = identity("en", ASR_URL + "&variant=gemini", "a.en");
        assertNotNull(enhanced);
        assertNotEquals(regular, enhanced);
        assertNotEquals(regular, identity("en", ASR_URL + "&name=null", "a.en"));
        assertEquals(enhanced, identity("de", ASR_URL + "&variant=gemini&tlang=de", "ta.en.de"));
    }
}
