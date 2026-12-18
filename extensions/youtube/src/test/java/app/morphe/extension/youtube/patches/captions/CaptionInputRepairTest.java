/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.request;
import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.p;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/** Replay of the original stream and repair of translated rolling captions before native parsing. */
public class CaptionInputRepairTest {
    @Test
    public void noProgressBulkReadDoesNotSpinOrLoseTheNextByte() throws Exception {
        byte[] bytes = {0, 1, 2, 3};
        var input = new ByteArrayInputStream(bytes) {
            boolean stalled;
            @Override public int read(byte[] b, int off, int len) {
                if (stalled) throw new AssertionError("bulk read retried without progress");
                stalled = true;
                return 0;
            }
            @Override public int read() {
                stalled = false;
                return super.read();
            }
        };
        var copy = CaptionInputReplay.copy(input, bytes.length);
        assertTrue(copy.complete);
        assertArrayEquals(bytes, copy.bytes);
    }

    @Test
    public void shortReadsAndCapacityTransitionsReplayTheEntireStream() throws Exception {
        var random = new java.util.Random(6147);
        for (int limit : new int[]{0, 1, 8191, 8192, 8193, 16384, 65535}) {
            for (int delta = -2; delta <= 3; delta++) {
                byte[] bytes = new byte[Math.max(0, limit + delta)];
                random.nextBytes(bytes);
                var input = new ByteArrayInputStream(bytes) {
                    @Override public int read(byte[] b, int off, int len) {
                        return super.read(b, off, Math.min(len, random.nextInt(127) + 1));
                    }
                };
                assertReplay(bytes, input, limit);
            }
        }
    }

    private static void assertReplay(byte[] bytes, InputStream input, int limit) throws IOException {
        var copy = CaptionInputReplay.copy(input, limit);
        assertEquals(bytes.length <= limit, copy.complete);
        assertArrayEquals(Arrays.copyOf(bytes, Math.min(bytes.length, limit + 1)), copy.bytes);
        assertArrayEquals(bytes, copy.input.readAllBytes());
    }

    @Test
    public void replaysEmptyExactAndOversizedInputsWithoutChangingLineBreaks() throws IOException {
        byte[] text = "<p>A\n\nB\n</p>".getBytes(StandardCharsets.UTF_8);
        assertReplay(new byte[0], InputStream.nullInputStream(), 10);
        assertReplay(text, new ByteArrayInputStream(text), 1024);
        assertReplay(text, new ByteArrayInputStream(text), text.length);
        byte[] large = new byte[8192];
        for (int i = 0; i < large.length; i++) large[i] = (byte) i;
        assertReplay(large, new ByteArrayInputStream(large), 31);
    }

    @Test
    public void sharedTrackRoutingRepairsInputAndRetainsParserOwnedClose() throws Exception {
        byte[] source = utf(document("<w t='0' id='1' ws='1'/>", p(0, 2000, "one") + br(1000, 1000)
                + br(1500, 2000) + p(2000, 4000, "two")));
        boolean[] closed = {false};
        InputStream original = new ByteArrayInputStream(source) {
            @Override public void close() {
                closed[0] = true;
            }
        };
        Track track = new Track();
        try {
            TranslatedCaptionPensPatch.setParsedRequest(request(track));
            assertEquals(1, track.vssReads);
            try (var repaired = TranslatedCaptionPensPatch.repairPublisherInput(original)) {
                assertEquals(2, CaptionXml.read(repaired.readAllBytes()).getElementsByTagName("p").getLength());
                assertFalse(closed[0]);
            }
            assertTrue(closed[0]);
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
        // A non-caption request must clear the previous translated decoder state.
        InputStream next = new ByteArrayInputStream(source);
        assertSame(next, TranslatedCaptionPensPatch.repairPublisherInput(next));
    }

    @Test
    public void failedSourceGetterClearsRepairAndPreservesTranslatedStyle() throws Exception {
        Track track = new Track();
        var request = request(track);
        try {
            TranslatedCaptionPensPatch.setParsedRequest(request);
            track.urlUnavailable = true;
            TranslatedCaptionPensPatch.setParsedRequest(request);
            assertEquals(Integer.MIN_VALUE, TranslatedCaptionPensPatch.getPenId(7));
            InputStream input = new ByteArrayInputStream(new byte[] {1});
            assertSame(input, TranslatedCaptionPensPatch.repairPublisherInput(input));
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    private static final class Track implements AutoTranslateCaptionsPatch.CaptionTrackInterface {
        int vssReads;
        boolean urlUnavailable;
        @Override
        public String patch_getLanguageCode() {
            return "de";
        }

        @Override
        public String patch_getVssId() {
            vssReads++;
            return "ta.en.de";
        }

        @Override
        public String patch_getUrl() {
            if (urlUnavailable) throw new NoSuchMethodError("URL getter unavailable");
            return "https://www.youtube.com/api/timedtext?kind=asr&lang=en&tlang=de";
        }

        @Override
        public AutoTranslateCaptionsPatch.CaptionTrackInterface patch_copyTranslation(
                String languageCode, String url, String vssId, CharSequence label) {
            throw new UnsupportedOperationException();
        }
    }

    private static byte[] repair(byte[] input) {
        return TranslatedRollingCaptionPolicy.repair(input, CaptionXml.read(input));
    }

    private static byte[] utf(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String document(String body) {
        return document("<w id='1' ws='1'/>", body);
    }

    private static String document(String window, String body) {
        return "<timedtext format='3'><head><ws id='1' mh='2'/></head><body>"
                + window + body + "</body></timedtext>";
    }

    private static String br(int t, int d) {
        return "<p t='" + t + "' d='" + d + "' w='1' a='1'>\n</p>";
    }

    private static List<String> paragraphs(byte[] bytes) throws Exception {
        NodeList ps =
                DocumentBuilderFactory.newInstance()
                        .newDocumentBuilder()
                        .parse(new ByteArrayInputStream(bytes))
                        .getElementsByTagName("p");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < ps.getLength(); i++) {
            Element e = (Element) ps.item(i);
            out.add(String.join("|", e.getAttribute("t"), e.getAttribute("d"), e.getAttribute("w"),
                    e.getAttribute("a"), e.getTextContent()));
        }
        return out;
    }

    @Test
    public void removesCapturedOrphanRunsButKeepsNormalTransitionsAndSpans() throws Exception {
        String a = p(8080, 4400, "<s t='0' p='3'>A &amp; X</s>");
        String b = p(12480, 5360, "<s t='0' p='4'>B</s><s t='226'> C</s>");
        String c = p(17840, 5519, "<s>Türkçe 😀</s>");
        String d = p(20160, 5199, "D");
        byte[] source = utf(document(a + br(11030, 1450) + br(12470, 2970)
                + b + br(15430, 2410) + br(17830, 2330) + c + br(20150, 3209) + d));
        byte[] fixed = repair(source);
        assertNotSame(source, fixed);
        assertEquals(paragraphs(utf(document(a + b + c + br(20150, 3209) + d))), paragraphs(fixed));
        String text = new String(fixed, StandardCharsets.UTF_8);
        assertTrue(text.contains("p=\"3\""));
        assertTrue(text.contains("p=\"4\""));
        assertTrue(text.contains("t=\"226\""));
        assertSame(fixed, repair(fixed));
    }

    private static void assertUnchanged(String xml) {
        byte[] source = utf(xml);
        assertSame(xml, source, repair(source));
    }

    private static final String RUN = p(8080, 4400, "A") + br(11030, 1450) + br(12470, 2970) + p(12480, 5360, "B");

    @Test
    public void repairRequiresAnUnambiguousRollingWindow() {
        String source = document(RUN);
        String window = "<w id='1' ws='1'/>";
        String style = "<ws id='1' mh='2'/>";
        assertUnchanged(source.replace("mh='2'", "mh='0'"));
        assertUnchanged(source.replace(window, ""));
        assertUnchanged(source.replace(style, ""));
        assertUnchanged(document(window + RUN));
        assertUnchanged(source.replace(style, "<ws mh='2'/>").replace(window, "<w id='1'/>"));
        for (String id : List.of("", " ")) {
            assertUnchanged(source.replace(style, "<ws id='" + id + "' mh='2'/>").replace("ws='1'", "ws='" + id + "'"));
        }
        assertUnchanged(source.replace(window, window + "<w id='1'/>"));
        assertUnchanged(source.replace(window, "<w id='' ws='1'/>"));
    }

    @Test
    public void encodedExternalEntityIsNeverExpanded() throws Exception {
        Path marker = Files.createTempFile("caption-entity-", ".txt");
        try {
            Files.write(marker, utf("PRIVATE_TEST_MARKER"));
            String xml =
                    "<?xml version='1.0' encoding='CP037'?>"
                            + "<!DOCTYPE timedtext [<!ENTITY x SYSTEM '"
                            + marker.toUri()
                            + "'>]>"
                            + document(
                                    p(8080, 4400, "&x;")
                                            + br(11030, 1450)
                                            + br(12470, 2970)
                                            + p(12480, 5360, "B"));
            byte[] source = xml.getBytes(Charset.forName("CP037"));
            assertSame(source, repair(source));
        } finally {
            Files.delete(marker);
        }
    }
}
