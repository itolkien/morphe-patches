/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertNotNull;

import org.w3c.dom.Document;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.LongFunction;

/** Native caption inputs shared by acquisition, selection and playback tests. */
final class CaptionFixtures {
    private CaptionFixtures() {}

    record LanguageTrack(String patch_getLanguageCode, String patch_getVssId)
            implements PreferredCaptionLanguagePatch.CaptionTrackInterface {}

    static TranslatedCaptionPensPatch.CaptionRequestInterface request(PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
        return () -> track;
    }

    record Track(String language, String vss, String url) implements AutoTranslateCaptionsPatch.CaptionTrackInterface {
        @Override public String patch_getLanguageCode() { return language; }
        @Override public String patch_getVssId() { return vss; }
        @Override public String patch_getUrl() { return url; }
        @Override public AutoTranslateCaptionsPatch.CaptionTrackInterface patch_copyTranslation(
                String language, String url, String vss, CharSequence label) {
            throw new AssertionError("Unexpected translation of a native track");
        }
    }

    record TextCue(String visible, String full, boolean shown) implements StableCaptionBlocks.Cue {
        TextCue(String visible, String full) { this(visible, full, true); }
        TextCue(String text) { this(text, text); }

        @Override public boolean patch_isCaptionVisible() { return shown; }
        @Override public int patch_getCaptionId() { return 0; }
        @Override public CharSequence patch_getOriginalCaptionVisible() { return visible; }
        @Override public CharSequence patch_getOriginalCaptionFull() { return full; }
        @Override public StableCaptionBlocks.Frame patch_getBlockFrame() { return null; }
        @Override public Object patch_copyBlockFrame(StableCaptionBlocks.Frame frame) {
            throw new UnsupportedOperationException();
        }
    }

    record Cue(int id, CharSequence text, StableCaptionBlocks.Frame frame)
            implements StableCaptionBlocks.Cue {
        @Override public boolean patch_isCaptionVisible() { return true; }
        @Override public int patch_getCaptionId() { return id; }
        @Override public CharSequence patch_getOriginalCaptionVisible() { return text; }
        @Override public CharSequence patch_getOriginalCaptionFull() { return text; }
        @Override public StableCaptionBlocks.Frame patch_getBlockFrame() { return frame; }
        @Override public Object patch_copyBlockFrame(StableCaptionBlocks.Frame f) {
            return new Cue(f.captionId(id), text, f);
        }
    }

    record Timeline(List<Long> times, LongFunction<List<?>> sample, StableCaptionBlocks.State state)
            implements StableCaptionBlocks.Timeline {
        Timeline(List<Long> times, LongFunction<List<?>> sample) { this(times, sample, null); }

        @Override public List<?> patch_getOriginalCaptions(long time) { return sample.apply(time); }
        @Override public StableCaptionBlocks.State patch_getBlockState() { return state; }
        @Override public List<Long> patch_getCaptionEventTimes() { return times; }
        @Override public void patch_setBlockState(StableCaptionBlocks.State state) {
            throw new UnsupportedOperationException();
        }
        @Override public StableCaptionBlocks.Timeline patch_mergeWith(StableCaptionBlocks.Timeline other) {
            throw new UnsupportedOperationException();
        }
    }

    static Document automaticDocument(String paragraphs) {
        var input = ("<timedtext format='3'><head><ws id='1' mh='2' ju='0' sd='3'/>"
                + "<wp id='1' ap='6' ah='20' av='100' rc='2' cc='40'/></head>"
                + "<body><w id='1' t='0' wp='1' ws='1'/>" + paragraphs + "</body></timedtext>")
                .getBytes(StandardCharsets.UTF_8);
        return CaptionXml.read(input);
    }

    static byte[] xml(String body) {
        return ("<timedtext format='3'><head><ws id='1' sd='3'/></head><body><w t='0' id='1'/>"
                        + body
                        + "</body></timedtext>")
                .getBytes(StandardCharsets.UTF_8);
    }

    static String p(int t, int d, String s) {
        return "<p t='" + t + "' d='" + d + "' w='1'>" + s + "</p>";
    }

    static String s(int t, String text) {
        return "<s t='" + t + "'>" + text + "</s>";
    }

    static StableCaptionBlockPolicy policy(String body) {
        var policy = StableCaptionBlockPolicy.parseSource(CaptionXml.read(xml(body)));
        assertNotNull(policy);
        return policy;
    }
}
