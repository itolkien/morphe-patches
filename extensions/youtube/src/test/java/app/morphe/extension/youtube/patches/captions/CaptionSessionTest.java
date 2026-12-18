/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.FakeTranslator.session;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

@SuppressWarnings("DataFlowIssue")
public class CaptionSessionTest {
    private final Jobs jobs = new Jobs();

    @Test
    public void nativeChangeDoesNotAdmitLateCompanionOrExposeEntireRequestOnFailure() {
        var source = List.of(new StableCaptionBlockPolicy.Block(100, 4100, "One. Two.", true));
        var session = session(source, "en", "en", "de", (from, to, texts) -> List.of("Eins. Zwei."),
                jobs, ignored -> {}, failed -> fail("unexpected failure"));
        session.demand(100, 1);
        assertEquals("One.", session.snapshot(100, false, 100, "One.").primary);
        jobs.queue.remove().run();
        var last = session.snapshot(4000, false, 4000, "Two.");
        assertEquals("Two.", last.primary);
        assertEquals("", last.secondary);
        assertEquals("Eins. Zwei.", session.snapshot(4000, true, 4000, "Two.").secondary);
        var failure = session(source, "en", "de", null, (from, to, texts) -> {
            throw new CaptionSession.Failure("unsupported", 0, false);
        }, Runnable::run);
        failure.demand(100, 1);
        assertEquals("One.", failure.snapshot(100, false, 100, "One.").primary);
    }

    @Test
    public void pausedReloadExplainsOnlyAnUnstartedTranslationAtAnActiveCue() {
        var source = List.of(new CaptionInterval.Text(100, 2000, "source"));
        var waiting = session(source, "en", "en", "de", (from, to, texts) -> List.of("Quelle"),
                jobs, ignored -> {}, failed -> fail("unexpected failure"));
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(-1).status());
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(99).status());
        assertEquals(CaptionSession.SecondaryStatus.WAITING_FOR_PLAYBACK, waiting.observe(100).status());
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(2000).status());
        assertTrue(jobs.queue.isEmpty());
        waiting.demand(100, 1);
        assertEquals(CaptionSession.SecondaryStatus.PREPARING, waiting.observe(100).status());
        jobs.queue.remove().run();
        assertEquals("Quelle", waiting.snapshot(100).secondary);
        assertEquals(CaptionSession.SecondaryStatus.NONE, waiting.observe(100).status());

        var original = session(source, "en", "de", "en", (from, to, texts) -> texts,
                jobs, ignored -> {}, failed -> fail("unexpected failure"));
        assertEquals(CaptionSession.SecondaryStatus.NONE, original.observe(100).status());
        var retired = session(source, "en", "en", "de", (from, to, texts) -> texts,
                jobs, ignored -> {}, failed -> fail("unexpected failure"));
        retired.invalidate();
        assertEquals(CaptionSession.SecondaryStatus.NONE, retired.observe(100).status());
    }

    @Test
    public void bilingualWidthUsesExistingPairSpaceWithoutRetimingOrTranslatingAgain() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/captions/asr-native-wrap.srv3")) {
            assertNotNull(fixture);
            var policy = StableCaptionBlockPolicy.parseForStableBlocks(CaptionXml.read(fixture.readAllBytes()));
            assertNotNull(policy);
            String translation = "Eine kurze deutsche Übersetzung im Beispiel.";
            AtomicInteger requests = new AtomicInteger();
            var session = session(policy.sourceBlocks("en"), "en", "en", "de", (from, to, texts) -> {
                requests.incrementAndGet();
                return List.of(translation);
            }, Runnable::run);
            session.demand(40, 1);
            var cue = session.snapshot(40);
            assertNotNull(cue);
            assertTrue(cue.complete);
            assertEquals(40L, cue.start);
            assertEquals(5879L, cue.end);
            assertEquals(policy.sourceBlocks("en").getFirst().text, cue.primary);
            assertEquals(translation, cue.secondary);

            // Line/height model for the fixture, with different primary and secondary metrics.
            int firstWidth = fixtureWidth(cue.primary, 50, 80);
            int secondWidth = fixtureWidth(cue.secondary, 40, 80);
            int groupWidth = Math.max(firstWidth, secondWidth);
            int firstLines = fixtureLines(cue.primary, firstWidth).count();
            int secondLines = fixtureLines(cue.secondary, secondWidth).count();
            int sharedWidth = CaptionViewportPolicy.pairedLineLimit(secondWidth, firstWidth, 0, 0);
            assertEquals(50, groupWidth);
            assertEquals(2, firstLines);
            assertEquals(2, secondLines);
            assertEquals(50, sharedWidth);
            assertEquals(1, fixtureLines(cue.secondary, sharedWidth).count());
            assertEquals(108, firstLines * 22 + secondLines * 28 + 8);
            assertEquals(80, firstLines * 22 + 28 + 8);
            assertSame(cue, session.snapshot(41));
            assertNull(session.snapshot(5879));
            assertEquals(1, requests.get());
        }
    }

    private static int fixtureWidth(String text, int preferred, int cap) {
        return StableCaptionBlockPolicy.automaticDisplayWidth(preferred, cap, width -> fixtureLines(text, width));
    }

    private static StableCaptionBlockPolicy.Lines fixtureLines(String text, int width) {
        return new StableCaptionBlockPolicy.Lines((text.length() + width - 1) / width,
                Math.min(width, text.length()));
    }

    private static final FakeTranslator PREFIX_TARGET = (from, to, texts) ->
            texts.stream().map(text -> to + ":" + text).toList();

    private static final List<StableCaptionBlockPolicy.Block> SOURCE = List.of(
            new StableCaptionBlockPolicy.Block(0, 3000, "first source", true),
            new StableCaptionBlockPolicy.Block(4000, 7000, "second source", true),
            new StableCaptionBlockPolicy.Block(31000, 34000, "far source", true));

    private static final class Jobs implements Executor {
        final Queue<Runnable> queue = new ArrayDeque<>();
        public void execute(Runnable r) { queue.add(r); }
        void run() { while (!queue.isEmpty()) queue.remove().run(); }
    }

    @Test public void prefetchDoesNotCycleThroughEvictedTranslations() {
        assertBoundedPrefetch(1500, 4);
        assertBoundedPrefetch(300, 1);
    }

    private void assertBoundedPrefetch(int duration, float speed) {
        List<StableCaptionBlockPolicy.Block> cues = new ArrayList<>();
        for (int i = 0; i < 70; i++) cues.add(new StableCaptionBlockPolicy.Block(
                (long) i * duration, (long) (i + 1) * duration, "cue" + i, true));
        AtomicInteger calls = new AtomicInteger();
        var session = session(cues, "en", "de", null, (from, to, texts) -> {
            assertTrue("Prefetch must finish without revisiting evicted blocks", calls.incrementAndGet() < 30);
            return texts.stream().map(text -> "de:" + text).toList();
        }, Runnable::run);
        session.demand(0, speed);
        assertTrue(session.isActive());
        assertEquals("de:cue0", session.snapshot(0).primary);
        session.demand(6L * duration, speed);
        assertEquals("de:cue69", session.snapshot(69L * duration).primary);
        assertTrue(calls.get() <= 15);
    }

    @Test public void oversizedActiveCueIsAlreadySettledAtFirstPausedSample() {
        String text = "😀".repeat(StableCaptionBlockPolicy.MAX_BLOCK_CHARS + 1);
        var session = session(List.of(new CaptionInterval.Text(0, 3000, text)),
                "en", "de", "fr", (from, to, texts) -> {
                    fail("Provider input limit must be enforced independently of layout hints");
                    return null;
                }, jobs);
        session.demand(0, 1);
        var sample = session.snapshot(0, true);
        assertEquals(text, sample.primary);
        assertTrue(sample.sourceFallback);
        assertFalse(sample.complete);
        assertEquals(CaptionSession.SecondaryStatus.UNAVAILABLE, session.observe(-1).status());
        assertNull(session.observe(-1).retry());
        assertTrue(jobs.queue.isEmpty());
    }

    @Test public void queuedSeekChecksOnlyTheRequestedTextAndPreservesTheCodePointLimit() {
        String exact = "😀".repeat(StableCaptionBlockPolicy.MAX_BLOCK_CHARS);
        var far = new CaptionInterval() {
            @Override public long start() { return 60000; }
            @Override public long end() { return 63000; }
            boolean reached;
            @Override public String text() {
                assertTrue("Untouched future text should not be scanned at startup", reached);
                return exact + "!";
            }
        };
        var session = session(List.of(new CaptionInterval.Text(0, 3000, exact), far),
                "en", "de", null, (from, to, texts) -> {
                    assertEquals(List.of(exact), texts);
                    return List.of("ready");
                }, jobs);
        session.demand(0, 1);
        assertEquals(1, jobs.queue.size());
        far.reached = true;
        session.demand(61000, 1);
        assertEquals(exact + "!", session.snapshot(61000, true).primary);
        jobs.run();
        assertNull(session.observe(-1).retry());
        session.demand(0, 1);
        jobs.run();
        assertEquals("ready", session.snapshot(0, true).primary);
    }

    @Test public void expiredNativeRebindCannotUndoTheCurrentLineButARealSeekCan() {
        var source = List.of(new CaptionInterval.Text(287880, 290320, "previous"),
                new CaptionInterval.Text(290320, 292160, "current"));
        var session = session(source, "en", "en", "ar",
                (f, t, texts) -> texts, jobs);
        var state = new StableCaptionBlocks.State(false);
        var current = new StableCaptionBlocks.Frame(state, 290320, 290320);
        var delayed = new StableCaptionBlocks.Frame(state, 287880, 287880);
        var line = session.snapshot(current.providerTime(290591), false, 290591);
        assertEquals("current", line.primary);
        assertSame(line, session.snapshot(delayed.providerTime(290678), false, 290678));
        assertNull(session.snapshot(delayed.providerTime(292160), false, 292160));
        assertEquals("previous", session.snapshot(delayed.providerTime(288500), false, 288500).primary);
        assertEquals(290320, current.providerTime(290319)); // The host can issue the event just before onset.
        state.mergedTracks = new UploadedCaptionPair(null, null);
        assertEquals(287880, delayed.providerTime(290678));
    }

    @Test public void sameEventReadmissionUsesWallExposureAtTheExactThreshold() {
        var session = session(SOURCE, "en", "de", null, PREFIX_TARGET, jobs);
        session.demand(0, 1.5f);
        var waiting = session.snapshot(0);
        jobs.run();
        assertSame(waiting, session.snapshot(0, false, 751));
        assertEquals("de:first source", session.snapshot(0, false, 750).primary);
    }

    @Test public void sameLanguageNeedsNoProviderAndDuplicateOutputIsNotRequested() {
        var session = session(SOURCE, "en", "en", "en", (from, to, texts) -> {
            throw new AssertionError("No network for same-language output");
        }, jobs);
        session.demand(0, 1);
        jobs.run();
        var cue = session.snapshot(100);
        assertEquals("first source", cue.primary);
        assertEquals("", cue.secondary);
    }

    @Test public void partialProviderResultCannotShiftCaptions() {
        var session = session(SOURCE, "en", "de", null, (from, to, texts) -> List.of("wrong count"), jobs);
        session.demand(0, 1);
        jobs.run();
        assertEquals("first source", session.snapshot(100).primary);
        assertEquals("second source", session.snapshot(4100).primary);
    }

    @Test public void primaryPublishesBeforeSecondaryFinishes() {
        CaptionSession[] holder = new CaptionSession[1]; AtomicInteger updates = new AtomicInteger();
        holder[0] = session(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (t.equals("tr")) { assertTrue(updates.get() > 0); assertEquals("de:first source", holder[0].snapshot(100).primary); }
            return texts.stream().map(x -> t + ":" + x).toList();
        }, jobs, ignoredSession -> updates.incrementAndGet(), ignoredSession -> {});
        holder[0].demand(0, 1); jobs.run();
        assertEquals("tr:first source", holder[0].snapshot(100).secondary);
    }

    @Test public void transientRetryIsBoundedAndKeepsSuccessfulLanguage() {
        long[] now = {0}; AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        var session = session(SOURCE, "en", "de", "tr", (f,t,texts) -> {
            if (t.equals("de")) { first.incrementAndGet(); return texts.stream().map(x -> "de:" + x).toList(); }
            second.incrementAndGet(); throw new IOException("temporary");
        }, jobs, ignoredSession -> {}, ignoredSession -> {}, () -> now[0]);
        session.demand(0, 1); jobs.run(); now[0] = 999; session.demand(100, 1); jobs.run();
        assertEquals(1, second.get());
        now[0] = 1000; session.demand(200, 1); jobs.run();
        now[0] = 3000; session.demand(300, 1); jobs.run();
        now[0] = 60000; session.demand(400, 1); jobs.run();
        assertEquals(1, first.get()); assertEquals(3, second.get());
        assertEquals("de:first source", session.snapshot(400).primary);
    }
    @Test public void explicitRetryIsScopedToCurrentCueAndPreservesReadyPrimary() {
        long[] now = {0};
        AtomicInteger primary = new AtomicInteger(), secondary = new AtomicInteger();
        List<CaptionSession.SecondaryStatus> notifications = new ArrayList<>();
        var session = session(SOURCE, "en", "de", "tr", (from, to, texts) -> {
            if (to.equals("de")) primary.incrementAndGet();
            else if (secondary.incrementAndGet() <= 3) throw new CaptionSession.Failure("limited", 10000, true);
            return texts.stream().map(text -> to + ":" + text).toList();
        }, jobs, owner -> notifications.add(owner.observe(-1).status()), ignored -> {}, () -> now[0]);
        for (int i = 0; i < 3; i++) {
            now[0] = 10000L * i;
            session.demand(100, 1);
            jobs.run();
        }
        var action = session.observe(-1).retry();
        assertNotNull(action);
        assertEquals(CaptionSession.SecondaryStatus.TEMPORARY_FAILURE, notifications.get(notifications.size()-1));
        assertFalse(session.retry(action));
        now[0] += 10000;
        session.demand(4100, 1);
        assertEquals(CaptionSession.Recovery.RETIRED, session.recovery(action));
        assertFalse(session.retry(action));
        session.demand(100, 1);
        jobs.run();
        assertFalse(session.retry(action));
        assertEquals(1, primary.get());
        assertEquals("de:first source", session.snapshot(100).primary);
        assertNull(session.observe(-1).retry());
        session.invalidate();
        assertEquals(CaptionSession.Recovery.RETIRED, session.recovery(action));
    }

    @Test public void repeatedTapsAdmitOneRetryAndRetirementSilencesTheResult() {
        long[] now = {0};
        AtomicInteger calls = new AtomicInteger();
        var session = session(SOURCE, "en", "en", "tr", (from, to, texts) -> {
            if (calls.incrementAndGet() == 1) throw new IOException("transient");
            return texts;
        }, jobs, ignored -> {}, ignored -> {}, () -> now[0]);
        session.demand(100, 1); jobs.run();
        var action = session.observe(-1).retry();
        assertNotNull(action);
        now[0] = action.deadline();
        assertTrue(session.retry(action));
        assertFalse(session.retry(action));
        assertEquals(CaptionSession.Recovery.PENDING, session.recovery(action));
        jobs.run();
        assertEquals(2, calls.get());
        assertEquals(CaptionSession.Recovery.READY, session.recovery(action));
        assertEquals("first source", session.snapshot(100).secondary);
        session.invalidate();
        assertEquals(CaptionSession.Recovery.RETIRED, session.recovery(action));
    }

    @Test public void readingOnlyExposesCurrentSampleAndNeverDemandsWork() {
        var session = session(SOURCE, "en", "en", "tr", (from, to, texts) -> texts,
                jobs);
        assertNull(session.retainedAt(100));
        var sample = session.snapshot(100, true);
        assertSame(sample, session.retainedAt(2999));
        assertNull(session.retainedAt(3000));
        assertNull(session.retainedAt(-1));
        assertTrue(jobs.queue.isEmpty());
        session.invalidate();
        assertNull(session.retainedAt(100));
    }

    @Test public void onlyTheMissingLaneIsTranslated() {
        for (boolean missingPrimary : List.of(true, false)) {
            Jobs laneJobs = new Jobs();
            List<String> targets = new ArrayList<>();
            var session = session(SOURCE, "en", "tr", "de", (from, to, texts) -> {
                targets.add(to);
                return texts.stream().map(text -> to + ":" + text).toList();
            }, laneJobs, ignored -> {}, ignored -> fail("Translation failed"), missingPrimary, !missingPrimary);

            session.demand(0, 1);
            laneJobs.run();
            assertEquals(List.of(missingPrimary ? "tr" : "de"), targets);
            var cue = session.snapshot(100);
            assertEquals(missingPrimary ? "tr:first source" : "", cue.primary);
            assertEquals(missingPrimary ? "" : "de:first source", cue.secondary);
            assertTrue(cue.complete);
        }
    }

    @Test public void bothUploadedOutputsDoNotQueueOrReadTranslations() {
        FakeTranslator translator = new FakeTranslator() {
            public List<String> translate(String from, String to, List<String> texts) {
                throw new AssertionError("Both outputs are uploaded");
            }
            public String cached(String from, String to, String text) {
                throw new AssertionError("Uploaded slots do not need translation cache reads");
            }
        };
        var session = session(SOURCE, "en", "tr", "de", translator,
                jobs, ignoredSession -> {}, ignoredSession -> {}, false, false);
        session.demand(0, 1); assertTrue(jobs.queue.isEmpty());
        var cue = session.snapshot(100);
        assertEquals("", cue.primary); assertEquals("", cue.secondary); assertTrue(cue.complete);
    }

    @Test public void warmDemandSleepsUntilTheHorizonOrRateChanges() {
        List<String> sent = new ArrayList<>();
        var session = session(SOURCE, "en", "en", "de", (from, to, texts) -> {
            sent.addAll(texts);
            return texts;
        }, jobs, s -> {}, s -> fail());
        session.demand(0, 1);
        jobs.run();
        for (int i = 0; i < 1000; i++) session.demand(i, 1);
        assertTrue(jobs.queue.isEmpty());
        session.demand(999, 2);
        assertEquals(1, jobs.queue.size());
        jobs.run();
        assertEquals(List.of("first source", "second source", "far source"), sent);
        session.demand(31000, 1);
        session.demand(0, 1);
        assertTrue(jobs.queue.isEmpty());
    }

    @Test public void seekDuringPrimarySkipsTheObsoleteCompanionWithoutLosingPrimary() {
        List<String> sent = new ArrayList<>();
        CaptionSession[] holder = new CaptionSession[1];
        var session = holder[0] = session(SOURCE, "en", "de", "fr", (from, to, texts) -> {
            sent.add(to + texts);
            if (sent.size() == 1) holder[0].demand(31000, 1);
            return texts;
        }, jobs, s -> {}, s -> fail());
        session.demand(0, 1);
        jobs.run();
        assertEquals(List.of("de[first source, second source]", "de[far source]", "fr[far source]"), sent);
        session.demand(0, 1);
        jobs.run();
        assertEquals("fr[first source, second source]", sent.get(3));
        assertEquals(4, sent.size());
    }

    @Test public void changedRateAtSamePositionUpdatesHoldWithoutNewWork() {
        var session = session(SOURCE, "en", "de", null, (f, t, text) -> text,
                jobs, s -> {}, s -> fail());
        session.demand(1000, 2);
        assertEquals("", session.snapshot(1000).primary);
        jobs.run();
        assertEquals("", session.snapshot(1000).primary);
        session.demand(1000, 0.5f);
        assertTrue(jobs.queue.isEmpty());
        assertEquals("first source", session.snapshot(1000).primary);
    }

    @Test public void rejectedWorkerDoesNotWedgeTheSession() {
        AtomicInteger submits = new AtomicInteger();
        var session = session(SOURCE, "en", "de", null, (f, t, text) -> text,
                task -> {
                    if (submits.incrementAndGet() == 1) throw new java.util.concurrent.RejectedExecutionException();
                    task.run();
                }, s -> {}, s -> fail());
        try {
            session.demand(0, 1);
        } catch (java.util.concurrent.RejectedExecutionException expected) {
            // The native caller retains its original timeline.
        }
        session.demand(0, 1);
        assertEquals("first source", session.snapshot(0).primary);
        assertEquals(2, submits.get());
    }

    @Test public void gapAfterSeekDoesNotAdvertiseThePreviousProviderOutput() {
        var session = session(SOURCE, "en", "de", "fr", (from, to, text) -> text,
                Runnable::run);
        session.demand(100, 1);
        assertSame(session.snapshot(100), session.observe(-1).sample());
        assertEquals("first source", session.observe(-1).sample().secondary);
        // No visible native cue means no second snapshot or view preparation callback.
        session.demand(3000, 1);
        assertNull(session.retainedAt(3000));
        assertNull(session.observe(-1).sample());
        assertEquals(CaptionSession.SecondaryStatus.NONE, session.observe(-1).status());
        session.demand(4100, 1);
        assertNull(session.observe(-1).sample());
        assertSame(session.snapshot(4100), session.observe(-1).sample());
        assertEquals("second source", session.observe(-1).sample().secondary);
    }

    @Test public void urgentSourceRecoveryDoesNotAdmitALateCompanion() {
        var session = session(SOURCE, "en", "de", "fr", (from, to, texts) -> {
            if (to.equals("de")) throw new IOException();
            return texts.stream().map(text -> "fr:" + text).toList();
        }, jobs);
        session.demand(0, 1);
        assertEquals("", session.snapshot(0).primary);
        jobs.run();
        var last = session.snapshot(2995);
        assertEquals("first source", last.primary);
        assertEquals("", last.secondary);
        assertEquals(CaptionSession.SecondaryStatus.HELD, session.observe(-1).status());
        assertEquals("fr:first source", session.snapshot(2995, true).secondary);
    }
}
