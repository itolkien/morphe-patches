/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.p;
import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.policy;
import static org.junit.Assert.*;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.captions.CaptionFixtures.Track;

public class UploadedCaptionTracksTest {
    @Test public void pairingUsesOnlyAutomaticTranslationInputAndLeavesNativeIntervalsIntact() {
        var policy = policy(p(0, 5600,
                "<s t='0'>We found a quiet path through the woods.</s><s t='2800'> The bridge is still closed.</s>"));
        var automatic = new CaptionTracks.Track("asr", "en", "video", true, false, "");
        var uploaded = new CaptionTracks.Track("manual", "en", "video", false, false, "");
        var source = new CaptionTracks.Captured(automatic, policy, null);
        assertEquals(1, source.intervals(false).size());
        assertEquals(2, source.intervals(true).size());
        assertEquals(1, new CaptionTracks.Captured(uploaded, policy, null).intervals(true).size());
        var nativeCues = List.of(new CaptionInterval.Text(90, 2376, "Independent upload."));
        var nativeSource = new CaptionTracks.Captured(automatic, null, nativeCues);
        assertSame(nativeCues, nativeSource.intervals(true));
        assertSame(nativeCues, nativeSource.intervals(false));
    }

    @Test
    public void selectionUsesExactRenditionEvenWhenProviderLanguageAndSourceMatch() {
        var cyrillic = new CaptionTracks.Track("source", "sr-Cyrl", "video", false, false, "");
        var latin = new CaptionTracks.Track("source", "sr-Latn", "video", false, false, "");
        var translated = new CaptionTracks.Track("source", "sr-Cyrl", "video", false, true, "");
        assertEquals(cyrillic.language, latin.language);
        assertFalse(cyrillic.sameRendition(latin));
        assertFalse(cyrillic.sameRendition(translated));
        assertFalse(cyrillic.sameRendition(null));
        var norwegian = new CaptionTracks.Track("shared", "no", "video", false, true, "");
        var bokmal = new CaptionTracks.Track("shared", "nb", "video", false, true, "");
        assertEquals(norwegian.language, bokmal.language);
        assertFalse(norwegian.sameRendition(bokmal));
        assertTrue(cyrillic.sameRendition(new CaptionTracks.Track("source", "sr-Cyrl", "video", false, false, "")));
    }

    private static CaptionTracks.Track descriptor(Track track) {
        return new CaptionTracks.Track(AutoTranslateCaptionsPatch.sourceIdentity(track), track.language(), "26P1KyvrmjI", false, false, "");
    }
    private Track authored(String language) {
        return new Track(language, "." + language,
            "https://www.youtube.com/api/timedtext?v=26P1KyvrmjI&lang=" + language + "&caps=asr");
    }
    private static Object track(CaptionTracks.UploadedCandidate candidate) {
        assertNotNull(candidate);
        return candidate.track();
    }
    @Test
    public void nativeReuseRequiresTheExactSelectedFile() {
        var selected = authored("en");
        var first = CaptionTracks.findUploadedTrack(List.of(selected), "en", false, "26P1KyvrmjI");
        assertNotNull(first);
        assertTrue(first.matches(descriptor(selected)));
        assertTrue(first.matches(descriptor(new Track("en", ".en", selected.url() + "&sig=renewed"))));
        var unrelated = new Track("en", ".en", selected.url().replace("26P1KyvrmjI", "12345678901"));
        assertSame(selected, track(CaptionTracks.findUploadedTrack(List.of(unrelated, selected), "en", false, "26P1KyvrmjI")));
        assertTrue(first.matches(descriptor(authored("en"))));
        assertFalse(first.matches(descriptor(new Track("en", ".en", selected.url() + "&name=description"))));
        assertFalse(first.matches(descriptor(new Track("en", ".en.alternate", selected.url()))));
        assertFalse(first.matches(descriptor(new Track("en-GB", ".en", selected.url()))));
        assertFalse(first.matches(descriptor(new Track("en", ".en", selected.url().replace("26P1KyvrmjI", "12345678901")))));
    }

    @Test
    public void findsSecondLanguageInFullCatalogWithoutSelectingAnotherTrack() {
        var tr = authored("tr");
        var de = authored("de");
        assertSame(de, track(CaptionTracks.findUploadedTrack(List.of(tr, de), "de", false, "26P1KyvrmjI")));
        assertSame(tr, track(CaptionTracks.findUploadedTrack(List.of(de, tr), "tr", false, "26P1KyvrmjI")));
    }

    @Test
    public void originalSecondaryDoesNotRepeatTheResolvedDirectTrackLanguage() {
        var generic = authored("pt");
        assertNull(CaptionTracks.findOriginalSecondaryTrack(
                List.of(generic), "26P1KyvrmjI", "pt-PT", "pt"));
        var european = authored("pt-PT");
        assertSame(european, track(CaptionTracks.findOriginalSecondaryTrack(
                List.of(european, generic), "26P1KyvrmjI", "pt-PT", "pt-BR")));
    }

    @Test
    public void regionsAndScriptsDoNotCollapse() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("pt-BR")), "pt-PT", false, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("zh-Hans")), "zh-Hant", false, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr-Cyrl")), "sr-Latn", false, "26P1KyvrmjI"));
    }

    @Test
    public void appDefaultNeverDropsAnExplicitScript() {
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr")), "sr-Cyrl", true, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("sr")), "sr_Cyrl", true, "26P1KyvrmjI"));
        assertNull(CaptionTracks.findUploadedTrack(List.of(authored("zh-Hans")), "zh-Hant-TW", true, "26P1KyvrmjI"));
        var traditional = authored("zh-Hant");
        assertSame(traditional, track(CaptionTracks.findUploadedTrack(
            List.of(traditional), "zh-Hant-TW", true, "26P1KyvrmjI")));
    }
}
