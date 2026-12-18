/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.automaticDocument;
import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.p;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.TreeSet;

import app.morphe.extension.youtube.patches.captions.CaptionFixtures.TextCue;
import app.morphe.extension.youtube.patches.captions.CaptionFixtures.Timeline;

/** Native cues used as translation input and independently timed uploaded tracks. */
public class CaptionTimelineTest {
    private Timeline timeline(List<StableCaptionBlockPolicy.Block> blocks) {
        var events = new TreeSet<Long>();
        for (var block : blocks) {
            events.add(block.start);
            events.add(block.end);
        }
        return new Timeline(List.copyOf(events), time -> {
            var block = StableCaptionBlockPolicy.at(blocks, time);
            return List.of(new TextCue(block == null ? "" : block.text));
        });
    }

    private Timeline upload(String paragraphs) {
        var document = CaptionXml.read(("<timedtext format='3'><body><w t='0' id='1'/>"
                + paragraphs + "</body></timedtext>").getBytes(StandardCharsets.UTF_8));
        var policy = StableCaptionBlockPolicy.parseManual(document);
        assertNotNull(policy);
        return timeline(policy.sourceBlocks("en", false));
    }

    @Test
    public void mixedUploadsKeepCompleteSourceCuesAndReadEachVisibleLaneAtItsOwnTime() {
        var document = automaticDocument(
                p(0, 1300, "One.") + p(1000, 1000, "Two."));
        var track = new CaptionTracks.Track("a.en", "en", "video", true, false, "");
        var original = timeline(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "One.", true),
                new StableCaptionBlockPolicy.Block(1000, 2000, "Two.", true)));
        var upload = timeline(List.of(new StableCaptionBlockPolicy.Block(40, 2500, "Hallo", true)));
        for (boolean stable : List.of(true, false)) {
            var state = new StableCaptionBlocks.State(true);
            state.policy = stable ? StableCaptionBlockPolicy.parseForStableBlocks(document) : null;
            state.captured = CaptionTracks.Captured.fromXml(track, document, state.policy);
            assertTrue(state.captured.policy().nativeTiming);
            var groups = state.captured.intervals(true);
            assertEquals(1, groups.size());
            assertEquals("One. Two.", groups.getFirst().text());
            state.unmergedPrimary = original;
            state.mergedTracks = new UploadedCaptionPair(null, upload);
            var session = FakeTranslator.session(groups, "en", "en", "de", (from, to, texts) -> {
                throw new AssertionError("An uploaded translation must not trigger a request");
            }, Runnable::run, ignored -> {}, ignored -> {}, true, false);
            for (int time : List.of(100, 1100, 2100, 100)) {
                var frame = new StableCaptionBlocks.Frame(state, time, time);
                session.demand(time, 1);
                var sample = session.snapshot(time, true, time, frame.sourceText(new TextCue("Hallo")));
                var shown = frame.lanes(time, sample);
                String expected = time < 1000 ? "One." : time < 2000 ? "Two." : "";
                assertEquals(expected, shown.primary());
                assertEquals("Hallo", shown.secondary());
                var current = frame.lanes(time, session.retainedAt(time));
                var reading = DualCaptionOverlay.Reading.visible(shown, current, true, true);
                assertEquals(expected, reading.primary());
                assertEquals("Hallo", reading.secondary());
                assertNull(DualCaptionOverlay.Reading.visible(shown, frame.lanes(2500, null), true, true));
            }
        }
    }

    @Test
    public void uploadedTracksKeepTheirOwnTextAndGapsWithoutMachineTranslation() {
        var first = upload(p(40, 4049, "First original")
                + p(5125, 4285, "First before gap") + p(9460, 5105, "First after gap")
                + p(15501, 1157, "First question"));
        var second = upload(p(40, 4049, "Second original") + p(5099, 4630, "Second before gap"));
        var tracks = new UploadedCaptionPair(first, second);
        var both = tracks.at(100, "machine Turkish", "machine German", 0);
        assertEquals("First original", both.primary());
        assertEquals("Second original", both.secondary());

        var secondOnly = tracks.at(9430, "machine Turkish", "machine German", 0);
        assertEquals("", secondOnly.primary());
        assertEquals("Second before gap", secondOnly.secondary());
        assertEquals(5099, secondOnly.secondKey());

        assertEquals("First before gap", tracks.at(9409, "", "", 0).primary());
        assertEquals("First after gap", tracks.at(9460, "", "", 0).primary());

        var firstOnly = tracks.at(15501, "fake question", "invented German", 0);
        assertEquals("First question", firstOnly.primary());
        assertEquals("", firstOnly.secondary());
    }

    @Test public void visibleWindowsKeepTheirLineBreaksAndHiddenTextDoesNotLeak() {
        var track = new Timeline(List.of(0L), time -> List.of(new TextCue("first  speaker\n[music]"),
                new TextCue("retired", "retired", false), new TextCue("second speaker")));
        var frame = new UploadedCaptionPair(null, track).at(0, "primary", "", 0);
        assertEquals("first  speaker\n[music]\nsecond speaker", frame.secondary());
        assertEquals("primary", frame.primary());
    }

    @Test public void translatesEachWholePhraseOnceDespiteProgressiveReveals() {
        var single = new Timeline(List.of(0L, 100L, 500L, 2000L),
                time -> List.of(new TextCue(time < 500 ? "Hello" : "Hello world", "Hello world")));
        assertEquals(List.of(new CaptionInterval.Text(0, 2000, "Hello world")), NativeCaptionSource.read(single, () -> true));

        var next = new Timeline(List.of(0L, 1000L, 1200L, 1500L, 2500L),
                time -> List.of(new TextCue("word", time < 1000 ? "first phrase" : "second phrase")));
        assertEquals(List.of(new CaptionInterval.Text(0, 1000, "first phrase"),
                new CaptionInterval.Text(1000, 2500, "second phrase")), NativeCaptionSource.read(next, () -> true));
    }

    @Test public void keepsConcurrentWindowsAndUnicodeWithoutRemovingJoiners() {
        String persian = "می\u200cروم";
        String emoji = "👩\u200d💻";
        var timeline = new Timeline(List.of(10L, 1500L), time -> List.of(
                new TextCue("", "\u200b" + persian + " " + emoji + "\u200b"), new TextCue("", "日本語")));
        var intervals = NativeCaptionSource.read(timeline, () -> true);
        assertNotNull(intervals);
        assertEquals(persian + " " + emoji + " 日本語", intervals.getFirst().text());
    }
}
