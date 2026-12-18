/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.*;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import app.morphe.extension.youtube.patches.captions.CaptionTrackRequest.Line;

public class TranscriptExportFormatTest {
    @Rule public TemporaryFolder cache = new TemporaryFolder();

    private String save(TranscriptExportFormat format, List<Line> lines) throws IOException {
        var bytes = new ByteArrayOutputStream();
        assertEquals(format.save(cache.getRoot(), lines, () -> bytes), bytes.size() > 0);
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    public void srtUsesSourceTimesAndSequentialIndicesWithoutInventingEndTimes() throws IOException {
        assertEquals("""
                1
                00:00:00,005 --> 00:00:00,025
                First

                2
                100:00:59,999 --> 100:01:00,001
                second
                line

                """, save(TranscriptExportFormat.SRT, List.of(
                new Line(360059999, 2, "second\rline"), new Line(5, 20, "First"))));
    }

    @Test
    public void nullOpenAndShortWriteFailuresPropagateAndReleaseThePrivateStage() {
        var format = TranscriptExportFormat.TXT;
        var rows = List.of(new Line(0, 0, "Hello".repeat(4_000)));
        assertThrows(IOException.class, () -> format.save(cache.getRoot(), rows, () -> null));
        var failing = new OutputStream() {
            int delivered;
            @Override
            public void write(int one) throws IOException {
                if (delivered == 401) throw new IOException("Synthetic provider short write");
                delivered++;
            }
        };
        assertThrows(IOException.class, () -> format.save(cache.getRoot(), rows, () -> failing));
        assertEquals(401, failing.delivered);
        assertEquals(0, cache.getRoot().list().length);
    }

    @Test
    public void closeFailurePreventsAReportedSave() {
        var failing = new ByteArrayOutputStream() {
            @Override public void close() throws IOException { throw new IOException("Synthetic close failure"); }
        };
        var error = assertThrows(TranscriptExportFormat.DestinationFailure.class,
                () -> TranscriptExportFormat.TXT.save(cache.getRoot(),
                        List.of(new Line(0, 0, "accepted bytes")), () -> failing));
        assertEquals("Synthetic close failure", error.getCause().getMessage());
        assertEquals("accepted bytes", failing.toString(StandardCharsets.UTF_8));
        assertEquals(0, cache.getRoot().list().length);
    }

    @Test public void mixedTimingNeverSilentlyDropsSpeechOrOpensDestination() throws IOException {
        for (var bad : List.of(new Line(100, 0, "missing"), new Line(-1, 5, "invalid"),
                new Line(Long.MAX_VALUE, 2, "overflow"))) {
            var document = List.of(new Line(0, 40, "first"), new Line(2, 5, "later"), bad);
            for (var format : List.of(TranscriptExportFormat.SRT, TranscriptExportFormat.WEBVTT)) {
                assertFalse(format.save(cache.getRoot(), document, () -> {
                    throw new AssertionError("partial export");
                }));
            }
            assertEquals("first\nlater\n" + bad.text(), save(TranscriptExportFormat.TXT, document));
        }
    }

    @Test public void brokenUnicodeCannotOverwriteTheChosenDocument() {
        for (var format : TranscriptExportFormat.values()) {
            var broken = List.of(new Line(0, 1000, "source \uD800"));
            assertThrows(IOException.class, () -> format.save(cache.getRoot(), broken, () -> {
                throw new AssertionError("Opened destination after encoding failed");
            }));
            assertEquals(0, cache.getRoot().list().length);
        }
    }
}
