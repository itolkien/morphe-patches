/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public class CaptionBlockTranslatorTest {
    private final Fixture f = new Fixture();

    private static List<String> request(CaptionSession.Translator provider, String from, String to,
                                        List<String> texts) throws IOException {
        return request(provider, from, to, texts, () -> true);
    }

    private static List<String> request(CaptionSession.Translator provider, String from, String to,
                                        List<String> texts, BooleanSupplier active) throws IOException {
        var result = provider.translateBatch(from, to, texts, active, () -> true, ignored -> {});
        assertNull(result.failures());
        return result.values();
    }

    private static class Reply extends HttpURLConnection {
        final byte[] bytes;
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        boolean closed, disconnected, outputClosed;
        String retry, redirect, date;
        Reply(int status, String body) throws Exception {
            super(new URL("https://test.invalid")); responseCode = status;
            bytes = body.getBytes(StandardCharsets.UTF_8);
        }
        public void connect() {}
        public boolean usingProxy() { return false; }
        public void disconnect() { disconnected = true; }
        public int getResponseCode() throws IOException { return responseCode; }
        public String getHeaderField(String key) { return "Retry-After".equals(key) ? retry : "Location".equals(key) ? redirect : "Date".equals(key) ? date : null; }
        public InputStream getInputStream() { return new ByteArrayInputStream(bytes) {
            public void close() throws IOException { closed = true; super.close(); }
        }; }
        public InputStream getErrorStream() { return getInputStream(); }
        public OutputStream getOutputStream() { return new FilterOutputStream(sent) {
            public void close() throws IOException { outputClosed = true; super.close(); }
        }; }
    }
    private static final class Fixture implements CaptionBlockTranslator.Clock {
        final Deque<Reply> replies = new ArrayDeque<>();
        final List<String> urls = new ArrayList<>();
        long now;
        final CaptionBlockTranslator transport = new CaptionBlockTranslator(url -> {
            urls.add(url);
            if (replies.isEmpty()) throw new IOException("Unexpected request");
            return replies.remove();
        }, this);
        final CaptionSession.Translator translator = transport.forDocument(() -> true);

        @Override public long millis() { return now; }
        @Override public void pause(long millis) { now += millis; }

        Reply add(int code, String body) throws Exception {
            Reply reply = new Reply(code, body);
            replies.add(reply);
            return reply;
        }
        List<String> translate(String... texts) throws IOException {
            return request(translator, "en", "de", Arrays.asList(texts));
        }

        CaptionSession.TranslationBatch batch(String... texts) throws IOException {
            return translator.translateBatch("en", "de", Arrays.asList(texts), () -> true, () -> true, ignored -> {});
        }

        CaptionSession.Failure assertFailed(String... texts) throws IOException {
            var result = batch(texts);
            assertEquals(Collections.nCopies(texts.length, null), result.values());
            assertNotNull(result.failures());
            assertEquals(texts.length, result.failures().length);
            for (var failure : result.failures()) assertNotNull(failure);
            return result.failures()[0];
        }
    }
    private static String ms(String... values) throws Exception {
        JSONArray out = new JSONArray();
        for (String value : values) out.put(new org.json.JSONObject().put("translations",
                new JSONArray().put(new org.json.JSONObject().put("text", value).put("to", "de"))));
        return out.toString();
    }
    private static String google(String value) {
        return new JSONArray().put(new JSONArray().put(value)).toString();
    }

    @Test public void bothProvidersCoolingDownShowSourceAndRecoverAtTheExistingDeadline() throws Exception {
        f.add(429, "").retry = "60";
        f.add(429, "").retry = "60";
        f.translator.translateBatch("en", "de", List.of("prior"), () -> true, () -> true, ignored -> fail());
        var session = new CaptionSession(List.of(new CaptionInterval.Text(0, 3000, "one")),
                "en", "de", "fr", f.translator, Runnable::run, ignored -> {}, ignored -> {}, () -> f.now, true, true);
        session.demand(0, 1);
        assertEquals("one", session.snapshot(0).primary);
        assertTrue(session.observe(-1).sample().sourceFallback);
        assertEquals(2, f.urls.size());
        var retry = session.observe(-1).retry();
        assertNotNull(retry);
        assertFalse(session.retry(retry));
        f.now = retry.deadline();
        f.add(200, google("eins"));
        f.add(200, google("un"));
        session.demand(0, 1);
        var ready = session.snapshot(0, true);
        assertEquals("eins", ready.primary);
        assertEquals("un", ready.secondary);
        assertEquals(4, f.urls.size());
    }

    @Test public void committedSeekYieldsBetweenSerialSendsAndKeepsCompletedText() throws Exception {
        var cues = List.of(new CaptionInterval.Text(0, 3000, "one"),
                new CaptionInterval.Text(3000, 6000, "two"),
                new CaptionInterval.Text(6000, 9000, "three"),
                new CaptionInterval.Text(90000, 93000, "landing"));
        var session = new CaptionSession(cues, "en", "en", "de", f.translator,
                Runnable::run, ignored -> {}, ignored -> fail(), () -> f.now, true, true);
        f.replies.add(new Reply(200, google("eins")) {
            @Override public int getResponseCode() {
                session.demand(90000, 1);
                session.snapshot(90000);
                return 200;
            }
        });
        var next = f.add(200, google("Ziel"));
        f.add(200, google("zwei"));
        f.add(200, google("drei"));
        session.demand(0, 1);
        assertEquals(2, f.urls.size());
        assertTrue(next.sent.toString(StandardCharsets.UTF_8).contains("landing"));
        assertEquals("Ziel", session.snapshot(90400).secondary);

        session.demand(0, 1);
        assertEquals(4, f.urls.size());
        assertEquals("eins", session.snapshot(0).secondary);
        assertEquals("zwei", session.snapshot(3000).secondary);
        assertEquals("drei", session.snapshot(6000).secondary);
    }

    @Test public void replacementDocumentDoesNotInheritTextWhileCurrentDocumentReusesIt() throws Exception {
        var active = new AtomicBoolean(true);
        var river = f.transport.forDocument(active::get);
        f.add(200, google("Ufer"));
        assertEquals(List.of("Ufer"), request(river, "en", "de", List.of("bank")));
        assertEquals(List.of("Ufer"), request(river, "en", "de", List.of("bank")));
        assertEquals(1, f.urls.size());
        active.set(false);
        assertNull(river.cached("en", "de", "bank"));
        assertThrows(CancellationException.class, () -> request(river, "en", "de", List.of("bank")));
        f.add(200, google("Bank"));
        var finance = f.transport.forDocument(() -> true);
        assertNull(finance.cached("en", "de", "bank"));
        assertEquals(List.of("Bank"), request(finance, "en", "de", List.of("bank")));
        assertEquals(2, f.urls.size());
    }

    @Test public void queuedSessionWorkCannotSendOrPublishAfterItsDocumentRetires() throws Exception {
        var active = new AtomicBoolean(true);
        var queue = new ArrayDeque<Runnable>();
        var session = new CaptionSession(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "first", true)),
                "en", "de", null, f.transport.forDocument(active::get), queue::add,
                ignoredSession -> fail("Retired data was published"), ignoredSession -> fail("Retirement is not a provider failure"), true, true);
        session.demand(100, 1);
        assertEquals(1, queue.size());
        active.set(false);
        queue.remove().run();
        assertEquals(0, f.urls.size());
        assertFalse(session.isActive());
        assertNull(session.snapshot(100));
    }

    @Test public void newRequestForSameDocumentCanUseOnlyPreviouslyCompletedResultsOffline() throws Exception {
        var first = f.transport.forDocument(() -> true);
        f.add(200, google("completed"));
        request(first, "en", "de", List.of("done"));
        var pending = new WaitingReply(true, google("late"));
        f.replies.add(pending);
        var late = new FutureTask<>(() -> request(first, "en", "de", List.of("busy")));
        var thread = new Thread(late);
        thread.start();
        try {
            assertTrue(pending.entered.await(2, TimeUnit.SECONDS));
            var next = first.replaceRequest();
            pending.release.countDown();
            assertTrue(assertThrows(ExecutionException.class, () -> late.get(2, TimeUnit.SECONDS)).getCause()
                    instanceof CancellationException);
            assertNull(first.cached("en", "de", "done"));
            assertNull(next.cached("en", "de", "busy"));
            assertEquals(List.of("completed"), request(next, "en", "de", List.of("done")));
            assertEquals(2, f.urls.size());
        } finally {
            pending.release.countDown();
            thread.join(2000);
        }
    }

    @Test public void revocationWhileOpeningTheOutputStreamSendsNoCaptionBody() throws Exception {
        var current = new AtomicBoolean(true);
        var doc = f.transport.forDocument(current::get);
        var reply = new Reply(200, google("late")) {
            public OutputStream getOutputStream() {
                current.set(false);
                return super.getOutputStream();
            }
        };
        f.replies.add(reply);
        assertThrows(CancellationException.class, () -> request(doc, "en", "de", List.of("text")));
        assertEquals(0, reply.sent.size());
        assertTrue(reply.disconnected);
        assertEquals(1, f.urls.size());
    }

    @Test public void googleSendsEscapedTextWithExplicitSourceAndTarget() throws Exception {
        Reply reply = f.add(200, google("eins"));
        assertEquals(List.of("eins"), f.translate("<one>&"));
        assertTrue(reply.closed && reply.outputClosed && reply.disconnected);
        assertEquals(1, f.urls.size());
        assertTrue(f.urls.getFirst().startsWith("https://translate-pa.googleapis.com/"));
        assertEquals("[[[\"&lt;one&gt;&amp;\"],\"en\",\"de\"],\"wt_lib\"]", reply.sent.toString(StandardCharsets.UTF_8));
        assertEquals("application/json+protobuf", reply.getRequestProperty("Content-Type"));
        assertFalse(Objects.requireNonNull(reply.getRequestProperty("X-Goog-API-Key")).isBlank());
    }
    @Test public void googleAllowsInitialBurstThenReplenishesEightRequestsPerSecond() throws Exception {
        for (int i = 0; i < 20; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        assertEquals(0, f.now);
        for (int i = 20; i < 28; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        assertEquals(1000, f.now);
        f.now += 10000;
        for (int i = 28; i < 48; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        assertEquals(11000, f.now);
        f.add(200, google("eins")); f.translate("last");
        assertEquals(11125, f.now);
    }

    @Test public void sameLanguageReturnsImmutableOriginalWithoutNetwork() throws Exception {
        List<String> input = new ArrayList<>(List.of("hello"));
        List<String> result = request(f.translator, "zh-Hant", "ZH-hant", input);
        input.set(0, "changed");
        assertEquals(List.of("hello"), result);
        assertThrows(UnsupportedOperationException.class, () -> result.set(0, "bad"));
        assertTrue(f.urls.isEmpty());
    }
    @Test public void validatesInputsBeforeAnyNetwork() {
        for (List<String> values : Arrays.asList(List.<String>of(),
                Collections.singletonList((String)null), List.of("  "), List.of("x".repeat(513)),
                Arrays.asList("1","2","3","4","5","6"))) {
            assertThrows(IOException.class, () -> request(f.translator, "en", "de", values));
        }
        assertThrows(IOException.class, () -> request(f.translator, "en&key=x", "de", List.of("x")));
        assertTrue(f.urls.isEmpty());
    }

    @Test public void malformedGoogleFallsBackOnceToMicrosoft() throws Exception {
        f.add(200, "[]");
        Reply fallback = f.add(200, ms("ein zwei"));
        assertEquals(List.of("ein zwei"), f.translate("one two"));
        assertEquals(2, f.urls.size());
        assertTrue(f.urls.get(1).startsWith("https://edge.microsoft.com/"));
        assertEquals("[\"one two\"]", fallback.sent.toString(StandardCharsets.UTF_8));
    }

    @Test public void rejectsNonStringMicrosoftFieldsWithoutCaching() throws Exception {
        for (String field : Arrays.asList("text", "to")) {
            for (String invalid : Arrays.asList("null", "42", "{}")) {
                String text = field.equals("text") ? invalid : "\"eins\"";
                String language = field.equals("to") ? invalid : "\"de\"";
                Fixture attempt = new Fixture();
                attempt.add(500, "Google unavailable");
                attempt.add(200, "[{\"translations\":[{\"text\":" + text + ",\"to\":" + language + "}]}]");
                attempt.assertFailed("one");
                attempt.add(500, "Google unavailable"); attempt.add(200, ms("eins"));
                assertEquals(List.of("eins"), attempt.translate("one"));
                assertEquals(4, attempt.urls.size());
            }
        }
    }
    @Test public void rejectsNonStringGoogleSegmentsWithoutCaching() throws Exception {
        for (String invalid : Arrays.asList("null", "42", "{}")) {
            Fixture attempt = new Fixture();
            attempt.add(200, "[[" + invalid + "]]");
            attempt.add(500, "Microsoft unavailable");
            attempt.assertFailed("one");
            attempt.add(200, google("eins"));
            assertEquals(List.of("eins"), attempt.translate("one"));
            assertEquals(3, attempt.urls.size());
        }
    }
    @Test public void cacheIncludesSourceTargetAndEvictsOldestBeyond256() throws Exception {
        f.add(200, google("eins")); f.translate("one");
        assertEquals(List.of("eins"), f.translate("one")); assertEquals(1, f.urls.size());
        f.add(200, google("anderes")); request(f.translator, "fr", "de", List.of("one"));
        f.add(200, google("anders"));
        request(f.translator, "en", "nl", List.of("one"));
        for (int i = 0; i < 256; i++) { f.add(200, google("text")); f.translate("value" + i); }
        f.add(200, google("neu")); assertEquals(List.of("neu"), f.translate("one"));
        assertEquals(260, f.urls.size());
    }
    @Test public void retryAfterDatesUseServerTimeAndRemainBounded() throws Exception {
        String[] dates = {"Wed, 21 Oct 2015 07:31:00 GMT", "Wed, 21 Oct 2015 07:27:00 GMT",
                "Wed, 21 Oct 2015 08:28:00 GMT", "invalid"};
        long[] delays = {180000, 1000, 300000, 60000};
        for (int i = 0; i < dates.length; i++) {
            Fixture attempt = new Fixture();
            for (int provider = 0; provider < 2; provider++) {
                Reply reply = attempt.add(429, "limited");
                reply.date = "Wed, 21 Oct 2015 07:28:00 GMT";
                reply.retry = dates[i];
            }
            var failure = attempt.assertFailed("one");
            assertEquals(delays[i], failure.retryAfterMs);
            attempt.now = delays[i] - 1;
            attempt.assertFailed("one");
            assertEquals(2, attempt.urls.size());
            attempt.now = delays[i]; attempt.add(200, google("eins"));
            assertEquals(List.of("eins"), attempt.translate("one"));
        }
    }

    @Test public void verificationRedirectBacksOffOnlyGoogle() throws Exception {
        Reply challenge = f.add(302, "verify");
        challenge.redirect = "https://www.google.com/sorry/index?continue=opaque";
        f.add(500, "unavailable");
        f.assertFailed("one");
        assertTrue(challenge.disconnected);
        f.add(500, "still unavailable");
        f.assertFailed("one");
        assertEquals(3, f.urls.size());
        f.add(200, ms("eins"));
        assertEquals(List.of("eins"), f.translate("one"));
        f.now = 60000; f.add(200, google("zwei"));
        assertEquals(List.of("zwei"), f.translate("two"));
        assertEquals(5, f.urls.size());
    }

    @Test public void responseSizeIsBoundedAndResourcesCloseOnFailure() throws Exception {
        Reply r = f.add(200, "x".repeat(262145));
        Reply g = f.add(200, "null");
        f.assertFailed("one");
        assertTrue(r.closed && r.disconnected && g.closed && g.disconnected);
        assertEquals(2, f.urls.size());
    }
    @Test public void partialMicrosoftResultCachesValidSiblingAndRetriesOnlyMissingText() throws Exception {
        f.add(500, "unavailable"); f.add(500, "unavailable");
        f.add(200, ms("eins", ""));
        var result = f.batch("one", "two");
        assertEquals(Arrays.asList("eins", null), result.values());
        assertNull(result.failures()[0]);
        assertNotNull(result.failures()[1]);
        f.add(500, "unavailable"); Reply missing = f.add(200, ms("zwei"));
        assertEquals(List.of("eins", "zwei"), f.translate("one", "two"));
        assertEquals("[\"two\"]", missing.sent.toString(StandardCharsets.UTF_8));
    }

    @Test public void aSuccessfulSiblingDoesNotDiscardThePendingCuesRetryDelay() throws Exception {
        f.add(200, google("eins"));
        f.add(429, "limited").retry = "60";
        f.add(503, "unavailable");
        var source = List.of(new StableCaptionBlockPolicy.Block(0, 3000, "one", true),
                new StableCaptionBlockPolicy.Block(3000, 6000, "two", true));
        var session = new CaptionSession(source, "en", "de", null, f.translator,
                Runnable::run, ignoredSession -> {}, ignoredSession -> {}, () -> f.now, true, true);

        session.demand(0, 1);
        assertEquals("eins", session.snapshot(0).primary);
        f.now = 1000;
        session.demand(100, 1);
        assertEquals(3, f.urls.size());
        f.add(200, google("zwei"));
        f.now = 60_000;
        session.demand(3100, 1);
        assertEquals("zwei", session.snapshot(3100).primary);
        assertEquals(4, f.urls.size());
    }

    private static class WaitingReply extends Reply {
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final boolean body;
        WaitingReply(boolean body, String response) throws Exception { super(200, response); this.body = body; }
        void awaitRelease() throws IOException {
            entered.countDown();
            try { if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("Test response timed out"); }
            catch (InterruptedException interrupted) { throw new IOException(interrupted); }
            if (disconnected) throw new IOException("Disconnected");
        }
        public int getResponseCode() throws IOException { if (!body) awaitRelease(); return 200; }
        public InputStream getInputStream() {
            if (!body) return super.getInputStream();
            return new FilterInputStream(new ByteArrayInputStream(bytes)) {
                public int read(byte[] b, int offset, int length) throws IOException {
                    awaitRelease();
                    return super.read(b, offset, length);
                }
            };
        }
        public InputStream getErrorStream() { return null; }
        public void disconnect() { super.disconnect(); release.countDown(); }
    }
    @Test public void invalidationDisconnectsBlockedResponsesAndNeverStartsFallback() throws Exception {
        for (boolean microsoft : new boolean[]{false, true}) for (boolean body : new boolean[]{false, true}) {
            Fixture attempt = new Fixture();
            if (microsoft) attempt.add(500, "unavailable");
            WaitingReply reply = new WaitingReply(body, microsoft ? ms("eins") : google("eins"));
            attempt.replies.add(reply); AtomicBoolean active = new AtomicBoolean(true);
            FutureTask<List<String>> task = new FutureTask<>(() -> request(attempt.translator, "en", "de", List.of("one"), active::get));
            Thread thread = new Thread(task); thread.start();
            try {
                assertTrue(reply.entered.await(1, TimeUnit.SECONDS));
                active.set(false); attempt.transport.cancelInactive();
                ExecutionException failure = assertThrows(ExecutionException.class, () -> task.get(1, TimeUnit.SECONDS));
                assertTrue(failure.getCause() instanceof CancellationException);
                assertTrue(reply.disconnected);
                assertEquals(microsoft ? 2 : 1, attempt.urls.size());
            } finally { reply.release.countDown(); thread.join(1000); }
        }
    }

    @Test public void transportCleanupCannotReplaceSuccessfulReplyOrSkipDisconnect() throws Exception {
        Reply reply = new Reply(200, google("eins")) {
            @Override public InputStream getErrorStream() { throw new IllegalStateException("closed"); }
        };
        f.replies.add(reply);
        assertEquals(List.of("eins"), f.translate("one"));
        assertTrue(reply.disconnected);
        assertEquals(1, f.urls.size());
    }
}
