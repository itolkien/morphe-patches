/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.request;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.youtube.patches.captions.CaptionFixtures.LanguageTrack;
import app.morphe.extension.youtube.patches.captions.TranslatedCaptionPensPatch.CaptionRequestInterface;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class TranslatedCaptionPensPatchTest {
    private static final int DEFAULT_PEN = Integer.MIN_VALUE;

    private static final CaptionRequestInterface ORIGINAL = request(new LanguageTrack("tr", ".tr"));
    private static final CaptionRequestInterface TRANSLATED = request(new LanguageTrack("tr", "t.en.tr"));

    @After
    public void clearParsedRequest() {
        TranslatedCaptionPensPatch.setParsedRequest(null);
    }

    private static void assertClearsTranslation(CaptionRequestInterface request) {
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));
        TranslatedCaptionPensPatch.setParsedRequest(request);
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
    }

    @Test public void failedNativeGetterClearsPreviousTranslationState() {
        assertClearsTranslation(() -> {
            throw new IllegalStateException("getter unavailable");
        });
        assertClearsTranslation(() -> {
            throw new NoSuchMethodError("native ABI changed");
        });
    }

    @Test public void concurrentParsersDoNotShareState() throws Exception {
        var ready = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var translated = pool.submit(() -> parsePen(TRANSLATED, ready));
            var original = pool.submit(() -> parsePen(ORIGINAL, ready));
            assertEquals(DEFAULT_PEN, (int) translated.get(5, TimeUnit.SECONDS));
            assertEquals(7, (int) original.get(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private static int parsePen(CaptionRequestInterface request, CyclicBarrier ready) throws Exception {
        TranslatedCaptionPensPatch.setParsedRequest(request);
        ready.await(5, TimeUnit.SECONDS);
        return TranslatedCaptionPensPatch.getPenId(7);
    }

    private static final String PUBLISHER = """
            <timedtext format="3">
              <head>
                <wp id="9" ap="2" ah="80" av="15"/>
                <ws id="4" ju="2" pd="1" wfc="1122867" wfo="0"/>
                <pen id="7" fc="#FFFFFF" fo="190" bc="#000000" bo="0" fs="3" et="4" ec="#123456"/>
                <pen id="8" fc="#FF3399" fo="0"/>
              </head>
              <body>
                <p t="0" d="500" wp="9" ws="4" p="7">Bir &amp; iki</p>
                <p t="500" d="500" wp="9" ws="4" p="8">Üç</p>
              </body>
            </timedtext>
            """;

    @Test public void visibleCueWidePenRetainsNativePlacementAndOriginalInput() throws Exception {
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        assertPublisherInputUnchanged(PUBLISHER);
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
        assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(8));
        assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(0));
        assertTrue(TranslatedCaptionPensPatch.preservesPublisherPens());

        var attributes = new org.xml.sax.helpers.AttributesImpl();
        attributes.addAttribute("", "fc", "fc", "CDATA", "#FFFFFF");
        attributes.addAttribute("", "id", "id", "CDATA", "7");
        assertEquals("#ffffff", TranslatedCaptionPensPatch.explicitForegroundColor("#FFFFFF", attributes));
        attributes.setValue(1, "8");
        assertEquals("#FFFFFF", TranslatedCaptionPensPatch.explicitForegroundColor("#FFFFFF", attributes));

        assertPublisherInputUnchanged(PUBLISHER.replace(" p=\"7\">Bir &amp; iki",
                "><s p=\"7\">Bir &amp; iki</s>"));
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
    }

    @Test public void layeredSegmentedAndUnprovenPensKeepNativeFallback() throws Exception {
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        for (String unsupported : new String[]{
                PUBLISHER.replace("Bir &amp; iki", "<s p=\"7\">Bir</s><s p=\"8\"> iki</s>"),
                PUBLISHER.replace("Bir &amp; iki", "<s t=\"0\">Bir</s> iki"),
                PUBLISHER.replace("t=\"500\"", "t=\"0\""),
                PUBLISHER.replace("fo=\"190\"", "fo=\"1\""),
                PUBLISHER.replace("fc=\"#FFFFFF\"", "fc=\"#000000\""),
                PUBLISHER.replace("fs=\"3\"", "fs=\"3\" rb=\"1\""),
                PUBLISHER.replace("id=\"8\"", "id=\"7\""),
                PUBLISHER.replace("id=\"8\"", "id=\"8\" p=\"7\""),
                "<timedtext>",
        }) {
            assertPublisherInputUnchanged(PUBLISHER);
            assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
            assertPublisherInputUnchanged(unsupported);
            assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));
            assertFalse(TranslatedCaptionPensPatch.preservesPublisherPens());
        }
    }

    private static void assertPublisherInputUnchanged(String xml) throws Exception {
        byte[] source = xml.getBytes(StandardCharsets.UTF_8);
        try (var stream = TranslatedCaptionPensPatch.repairInput(new ByteArrayInputStream(source), true, false)) {
            assertArrayEquals(source, stream.readAllBytes());
        }
    }
}
