/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;

public class CaptionTrackRequestTest {
    @After
    public void restoreConnectionProvider() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void unverifiedCaptionDestinationNeverOpensAConnection() {
        AtomicInteger opens = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            opens.incrementAndGet();
            throw new IOException("Unexpected caption request");
        });

        assertThrows(IOException.class, () ->
                CaptionTrackRequest.openTimedText("https://example.org/api/timedtext?v=abcdefghijk"));
        assertEquals(0, opens.get());
    }

    private static HttpURLConnection timedTextReply(byte[] body) throws IOException {
        return new HttpURLConnection(new URL("https://www.youtube.com/api/timedtext")) {
            @Override public void connect() {}
            @Override public void disconnect() {}
            @Override public boolean usingProxy() { return false; }
            @Override public int getResponseCode() { return HTTP_OK; }
            @Override public ByteArrayInputStream getInputStream() { return new ByteArrayInputStream(body); }
        };
    }

    @Test
    public void verifiedCaptionRequestDoesNotFollowRedirects() throws Exception {
        var reply = timedTextReply("{\"events\":[]}".getBytes(StandardCharsets.UTF_8));
        Requester.setConnectionProvider(url -> {
            assertEquals("https://www.youtube.com/api/timedtext?v=abcdefghijk&fmt=json3", url.toString());
            return reply;
        });

        CaptionTrackRequest.openTimedText("https://www.youtube.com/api/timedtext?v=abcdefghijk");
        assertFalse(reply.getInstanceFollowRedirects());
    }

    @Test
    public void json3StyledFixtureRemainsTextOnlyForCopyTranscript() throws Exception {
        try (var input = getClass().getResourceAsStream("/captions/overlapping-styled.json3")) {
            var events = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8))
                    .getJSONArray("events");
            var lines = CaptionTrackRequest.parseLines(events);
            assertEquals(java.util.List.of("Kuzey ◆kapısı", "Güney girişi"),
                    lines.stream().map(CaptionTrackRequest.Line::text).toList());
        }
    }

    @Test
    public void json3DoesNotTruncateOrWrapTimestamps() throws Exception {
        JSONArray events = new JSONArray("""
                [{"tStartMs":1.75,"segs":[{"utf8":"fractional start"}]},
                 {"tStartMs":18446744073709551616,"segs":[{"utf8":"out of range"}]},
                 {"tStartMs":"200","dDurationMs":2.75,"segs":[{"utf8":"default duration"}]},
                 {"tStartMs":300,"dDurationMs":40,"segs":[{"utf8":"valid duration"}]}]
                """);
        assertEquals(java.util.List.of(new CaptionTrackRequest.Line(200, 2000, "default duration"),
                        new CaptionTrackRequest.Line(300, 40, "valid duration")),
                CaptionTrackRequest.parseLines(events));
    }

    @Test
    public void independentTimedTextRequestDoesNotReplayHeadersFromAnotherAccount() throws Exception {
        Map<String, String> previous = AuthUtils.getRequestHeader();
        var authorization = AuthUtils.class.getDeclaredField("authorization");
        var visitor = AuthUtils.class.getDeclaredField("visitorId");
        authorization.setAccessible(true);
        visitor.setAccessible(true);
        boolean previousIncognito = AuthUtils.isIncognito();
        try {
            AuthUtils.setRequestHeaders("https://www.youtube.com", Map.of(
                    "Authorization", "synthetic-test-auth", "X-Goog-Visitor-Id", "synthetic-visitor"));
            AuthUtils.setPageId("synthetic-page");
            AuthUtils.setIncognitoStatus(false);
            var reply = timedTextReply("{\"events\":[]}".getBytes(StandardCharsets.UTF_8));
            Requester.setConnectionProvider(url -> reply);
            assertEquals("synthetic-test-auth", AuthUtils.getRequestHeader().get("Authorization"));
            assertEquals(java.util.List.of(), CaptionTrackRequest.fetchLines(CaptionTrackRequest.openTimedText(
                    "https://www.youtube.com/api/timedtext?v=abcdefghijk"), false));
            assertEquals(java.util.Set.of("User-Agent"), reply.getRequestProperties().keySet());
        } finally {
            authorization.set(null, previous.get("Authorization"));
            visitor.set(null, previous.get("X-Goog-Visitor-Id"));
            AuthUtils.setPageId(previous.get("X-Goog-PageId"));
            AuthUtils.setIncognitoStatus(previousIncognito);
        }
    }

    @Test public void exportNeverReportsAPartialDocumentForMalformedTextRows() throws Exception {
        String first = "{\"tStartMs\":0,\"dDurationMs\":600,\"segs\":[{\"utf8\":\"start\"}]}";
        for (String invalid : List.of(
                "{\"segs\":{\"utf8\":\"lost text\"}}",
                "{\"segs\":[{\"utf8\":\"ok\"},\"another word\"]}",
                "{\"segs\":[{\"utf8\":123}]}",
                "\"unexpected speech\"")) {
            String payload = "{\"events\":[" + first + "," + invalid + "]}";
            assertThrows(org.json.JSONException.class, () -> CaptionTrackRequest.parseExport(payload));
        }
        // Null slots and positioning events contain no dialogue.
        assertEquals(1, CaptionTrackRequest.parseExport(
                "{\"events\":[null,{\"wWinId\":2},{\"segs\":[null]}," + first + "]}").size());
    }

    /**
     * Captions of a video with many uploaded tracks (arj7oStGLkU).
     */
    private static final String UPLOADED = """
            {"captions": {"playerCaptionsTracklistRenderer": {
              "captionTracks": [
                {"baseUrl": "https://www.youtube.com/api/timedtext?v=arj7oStGLkU&lang=ar", "languageCode": "ar", "isTranslatable": true},
                {"baseUrl": "https://www.youtube.com/api/timedtext?v=arj7oStGLkU&lang=en", "languageCode": "en", "isTranslatable": true},
                {"baseUrl": "https://www.youtube.com/api/timedtext?v=arj7oStGLkU&lang=en&kind=asr", "languageCode": "en", "kind": "asr", "isTranslatable": true},
                {"baseUrl": "https://www.youtube.com/api/timedtext?v=arj7oStGLkU&lang=es", "languageCode": "es", "isTranslatable": true}
              ],
              "audioTracks": [
                {"captionTrackIndices": [0, 1, 2, 3], "defaultCaptionTrackIndex": 1, "hasDefaultTrack": true}
              ],
              "defaultAudioTrackIndex": 0
            }}}
            """;

    @Test
    public void transcriptUsesUploadedTrackOfAppLanguage() throws Exception {
        var captions = CaptionTrackRequest.parseCaptions(new JSONObject(UPLOADED));
        assertEquals("https://www.youtube.com/api/timedtext?v=arj7oStGLkU&lang=es",
                captions.transcriptTrack(Locale.forLanguageTag("es")).url());
        assertEquals("https://www.youtube.com/api/timedtext?v=arj7oStGLkU&lang=en",
                captions.transcriptTrack(Locale.forLanguageTag("en-AU")).url());
    }

    @Test
    public void transcriptParsingPreservesExportTranslationMetadata() throws Exception {
        var captions = CaptionTrackRequest.parseCaptions(new JSONObject("""
                {"captions":{"playerCaptionsTracklistRenderer":{
                  "captionTracks":[{"baseUrl":"https://www.youtube.com/api/timedtext?v=example",
                    "languageCode":"en","isTranslatable":true}],
                  "audioTracks":[{"captionTrackIndices":[0]}]}}}
                """));
        assertEquals(0, captions.defaultIndex());
        assertTrue(captions.tracks().get(0).translatable());
        assertEquals(captions.tracks().get(0), captions.transcriptTrack(Locale.ENGLISH));
    }
}
