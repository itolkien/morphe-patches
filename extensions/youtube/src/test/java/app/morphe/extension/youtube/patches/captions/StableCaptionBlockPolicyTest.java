/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.automaticDocument;
import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.p;
import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.policy;
import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.s;
import static app.morphe.extension.youtube.patches.captions.CaptionFixtures.xml;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.util.List;
import java.util.Locale;

public class StableCaptionBlockPolicyTest {
    @Test
    public void completePrefixDoesNotDisablePlanningForLaterRevealsOrLinkedRows() {
        String start = p(100, 5000, "Opening\nwords");
        for (String tail : List.of(
                p(2000, 4000, s(0, "we") + s(500, " continue")),
                p(2000, 4000, s(20, "later")),
                p(2000, 4000, s(0, "today") + s(700, " ")),
                p(2000, 4000, "<s p='1'>pen</s>"),
                p(2000, 4000, "."),
                p(2000, 4000, " "),
                p(2000, 200, "nested"),
                "<p t='2000' d='1000' w='1' a='1'>\n</p>")) {
            var mixed = automatic(start + tail);
            assertNotNull(tail, mixed);
            assertFalse(tail, mixed.nativeTiming);
            assertFalse(tail, display(mixed, 80).isEmpty());
        }
    }

    @Test
    public void nativeWrapsProtectSpeakersAndOnlyRepairBadBreaks() {
        var policy = automatic(p(100, 3000, "with the\nteam"));
        assertEquals("with the team", policy.reflow("with the\nteam", false));
        assertNull(policy.reflow("we came\nback home", false));
        assertEquals("we came back home", policy.reflow("we came\nback home", true));
        assertEquals("come home.", policy.reflow("come home\n.", false));
        for (String protectedText : List.of("first\n>> next", "first\n  >> next", ">> A\n>> B",
                "- One\n- Two", "Hello\n— Other", "with the\n[music]", "Name:\nYes", ">>   \nHi",
                ",\n>> new turn", "first.\nSecond.", "extra\n\nspace", "a\nb\nc", "a\n", "\nb")) {
            assertNull(protectedText, policy.reflow(protectedText, true));
        }
    }

    private static StableCaptionBlockPolicy automatic(String paragraphs) {
        return StableCaptionBlockPolicy.parseForStableBlocks(automaticDocument(paragraphs), CaptionPhrasing.EN);
    }

    @Test
    public void completeAutomaticRowsBypassPlanningEvenWithOverlappingExpiries() {
        var rows = p(100, 5999, "Okay uncle, look. The thing is.\nWe're gathering.")
                + p(4050, 4161, "<s ac='240'>Is Şahin coming</s><s t='0'> with us?</s>");
        var complete = automatic(rows);
        assertNotNull(complete);
        assertTrue(complete.nativeTiming);
        assertTrue(complete.planDisplay(80, 60, true, (text, width) -> {
            throw new AssertionError("Native-complete rows must bypass temporal planning");
        }).isEmpty());
        var requests = complete.sourceBlocks("en", true);
        assertEquals(2, requests.size());
        assertEquals(100, requests.getFirst().start);
        assertEquals(4050, requests.getFirst().end);
        assertEquals("Is Şahin coming with us?", requests.getLast().text);
        assertEquals(8211, requests.getLast().end);
    }

    @Test
    public void onlyUnspacedJapaneseScriptNeighborsLoseTheInferredSeparator() {
        assertTrue(CaptionPhrasing.forLanguage("ja-JP").unspacedJoin("本日", "の"));
        assertFalse(CaptionPhrasing.CJK.unspacedJoin("本日 ", "の"));
        assertFalse(CaptionPhrasing.CJK.unspacedJoin("AI", "の"));
        assertFalse(CaptionPhrasing.forLanguage("ko").unspacedJoin("漢", "字"));
        var doc = CaptionXml.read(xml(p(0, 3000, s(0, "本日")) + p(1800, 3000, s(0, "の研究"))));
        var result = display(StableCaptionBlockPolicy.parseForStableBlocks(doc, CaptionPhrasing.CJK), 100);
        assertEquals("本日の研究", String.join("", texts(result)));
    }

    @Test
    public void weakBoundariesUseTheRenditionLanguageAndWholeWords() {
        assertTrue(CaptionPhrasing.forLanguage("de-DE").binds("mit ihnen", 4));
        assertTrue(CaptionPhrasing.TR.binds("onun GİBİ düşün", 5));
        assertFalse(CaptionPhrasing.EN.binds("onun gibi düşün", 5));
        assertFalse(CaptionPhrasing.TR.binds("onun gibisi", 5));
        assertFalse(CaptionPhrasing.TR.binds("test mi2", 5));
        assertTrue(CaptionPhrasing.HI.binds("सहायता से", 7));
        assertTrue(CaptionPhrasing.AR.binds("في العالم", 3));
        assertFalse(CaptionPhrasing.UNKNOWN.binds("the answer", 4));
        assertTrue(CaptionPhrasing.UNKNOWN.binds(">> hello", 3));
    }

    @Test
    public void longWrappedAsrSchemaLosesBothPoliciesOnlyAboveAtomLimit() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/captions/asr-native-wrap.srv3")) {
            assertNotNull(fixture);
            String xml = new String(fixture.readAllBytes(), StandardCharsets.UTF_8);
            int start = xml.indexOf("<p ");
            int end = xml.indexOf("</p>", start) + "</p>".length();
            String paragraph = xml.substring(start, end);
            int atomLimit = StableCaptionBlockPolicy.MAX_ATOMS;
            StringBuilder longXml = new StringBuilder(xml.substring(0, start));
            // One atom per paragraph. Keep the original 5839 ms duration, schema and line wrap.
            for (int i = 0; i <= atomLimit; i++) {
                longXml.append(paragraph.replace("t=\"40\"", "t=\"" + (40L + 6000L * i) + "\""));
            }
            byte[] input = longXml.append(xml.substring(end)).toString().getBytes(StandardCharsets.UTF_8);
            assertTrue(input.length < CaptionXml.MAX_BYTES);
            var document = CaptionXml.read(input);
            assertNotNull(document);
            var paragraphs = document.getElementsByTagName("p");
            assertEquals(atomLimit + 1, paragraphs.getLength());

            assertNull(StableCaptionBlockPolicy.parseForStableBlocks(document));
            assertNull(StableCaptionBlockPolicy.parseSource(document));

            var extra = paragraphs.item(atomLimit);
            extra.getParentNode().removeChild(extra);
            var stable = StableCaptionBlockPolicy.parseForStableBlocks(document);
            var source = StableCaptionBlockPolicy.parseSource(document);
            assertNotNull(stable);
            assertTrue(stable.nativeTiming);
            assertTrue(display(stable, 40).isEmpty());
            assertEquals(40L + 6000L * (atomLimit - 1), stable.sourceBlocks("en", false).getLast().start);
            assertNotNull(source);
            assertTrue(stable.traceSource().startsWith("atoms=" + atomLimit + " "));
            assertTrue(source.traceSource().startsWith("atoms=" + atomLimit + " "));
        }
    }

    @Test
    public void automaticRightJustificationWorksForRollingAndCompleteTracksOnlyInTheAsrGrid() {
        String header = "<timedtext format='3'><head><ws id='1' mh='2' ju='1' sd='3'/>"
                + "<wp id='1' ap='6' ah='20' av='100' rc='2' cc='40'/></head>"
                + "<body><w id='1' t='0' wp='1' ws='1'/>";
        String end = "</body></timedtext>";
        String text = "في عام 1988";
        var complete = readXml(header + p(40, 2600, text) + end);
        var direct = StableCaptionBlockPolicy.parseForStableBlocks(complete);
        assertNotNull(direct);
        assertTrue(direct.nativeTiming);
        assertTrue(display(direct, 40).isEmpty());
        assertNull(StableCaptionBlockPolicy.parseManual(complete));

        String timed = p(40, 2600, s(0, "في عام") + s(1100, " 1988")) + end;
        var document = readXml(header + timed);
        var rolling = StableCaptionBlockPolicy.parseForStableBlocks(document, CaptionPhrasing.AR);
        assertNotNull(rolling);
        var page = display(rolling, 800).getFirst();
        assertEquals(text, page.text);
        assertEquals(40, page.start);
        assertEquals(2640, page.end);
        assertEquals("1", document.getElementsByTagName("ws").item(0).getAttributes()
                .getNamedItem("ju").getNodeValue());

        for (String other : List.of(header.replace("ap='6' ah='20'", "ap='7' ah='50'"),
                header.replace(" rc='2'", ""), header.replace("cc='40'", "cc='29'"),
                header.replace("mh='2'", "mh='0'"), header.replace("sd='3'", "pd='2'"),
                header.replace("sd='3'", "wfc='1'"), header.replace("wp='1' ", ""))) {
            var protectedWindow = readXml(other + timed);
            assertNotNull(protectedWindow);
            assertNull(other, StableCaptionBlockPolicy.parseForStableBlocks(protectedWindow));
        }
    }

    @Test
    public void alreadyCenteredFrameRetainsItsNativeList() {
        var frame = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(false), 0, 0);
        var cue = new StableCaptionBlocks.Cue() {
            @Override public CharSequence patch_getOriginalCaptionFull() { return "native"; }
            @Override public boolean patch_isCaptionVisible() { return true; }
            @Override public int patch_getCaptionId() { return 0; }
            @Override public CharSequence patch_getOriginalCaptionVisible() { return "native"; }
            @Override public StableCaptionBlocks.Frame patch_getBlockFrame() { return frame; }
            @Override public Object patch_copyBlockFrame(StableCaptionBlocks.Frame requested) {
                assertSame(frame, requested);
                return this;
            }
        };
        List<?> original = List.of(cue);
        assertSame(original, StableCaptionBlocks.centerBlocks(original));
    }

    private static List<String> texts(List<StableCaptionBlockPolicy.Block> blocks) {
        return blocks.stream().map(block -> block.text).toList();
    }

    private static List<StableCaptionBlockPolicy.Block> display(StableCaptionBlockPolicy policy, int width) {
        return policy.planDisplay(width, width, true, StableCaptionBlockPolicyTest::measureDisplayText);
    }

    private static StableCaptionBlockPolicy.Lines measureDisplayText(String text, int limit) {
        BreakIterator boundaries = BreakIterator.getLineInstance(Locale.ROOT);
        boundaries.setText(text);
        int lines = 1, widest = 0, start = boundaries.first(), lineStart = start;
        for (int end = boundaries.next(); end != BreakIterator.DONE; end = boundaries.next()) {
            String candidate = text.substring(lineStart, end).stripTrailing();
            if (candidate.codePointCount(0, candidate.length()) > limit && start > lineStart) {
                String completed = text.substring(lineStart, start).stripTrailing();
                widest = Math.max(widest, completed.codePointCount(0, completed.length()));
                lineStart = start;
                lines++;
            }
            start = end;
        }
        String last = text.substring(lineStart).stripTrailing();
        return new StableCaptionBlockPolicy.Lines(lines, Math.max(widest, last.codePointCount(0, last.length())));
    }

    @Test
    public void automaticWidthKeepsShortTextOnOneLineAndUsesBoundedWidthBands() {
        assertEquals(20, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> measureDisplayText("short", width)));
        assertEquals(40, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> new StableCaptionBlockPolicy.Lines(2, 35)));
        assertEquals(50, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> new StableCaptionBlockPolicy.Lines(width >= 50 ? 2 : 3, width)));
        assertEquals(80, StableCaptionBlockPolicy.automaticDisplayWidth(40, 80,
                width -> new StableCaptionBlockPolicy.Lines(3, width)));
        assertEquals(32, CaptionViewportPolicy.preferredReadingWidth(36, 2f));
        assertEquals(20, CaptionViewportPolicy.preferredReadingWidth(36, 0.5f));
    }

    @Test
    public void preservesUnicodeWithoutSplittingAtomicText() {
        for (String text : List.of("שלום עולם", "مرحبا بالعالم", "日本語字幕", "👩🏽‍💻 merhaba")) {
            var b = policy(p(0, 3000, s(0, text))).plan(value -> true);
            assertEquals(text, b.get(0).text);
        }
    }

    @Test
    public void borrowsShortUnclearedGapButNeverRevivesExplicitClear() {
        var p = policy(p(0, 1000, "first") + p(2500, 1000, "second"));
        var blocks = p.plan(text -> text.length() <= 6);
        assertEquals(2500, blocks.get(0).end);
        assertEquals(0, p.templateTime(2000));
        assertNotNull(StableCaptionBlockPolicy.at(blocks, 2000));
        var cleared = policy(p(0, 3000, "first") + p(1000, 1000, "") + p(2500, 1000, "second"));
        assertEquals(-1, cleared.templateTime(2000));
        assertNull(StableCaptionBlockPolicy.at(cleared.plan(text -> true), 2000));
        assertEquals(-1, cleared.templateTime(-1));
        assertEquals(-1, cleared.templateTime(4000));
    }

    @Test
    public void timedPhrasesWithoutSpacesBreakAtTheSourceBoundary() {
        assertTimedBreak("今日は日本語を勉強します。", "明日は友達と学校に行きます。", 26);
        assertTimedBreak("今天我们一起学习中文。", "明天我们一起去学校。", 14);
    }

    private static void assertTimedBreak(String first, String second, int width) {
        var source = policy(p(0, 6000, s(0, first) + s(3000, second)));
        var blocks = source.plan(text -> text.codePointCount(0, text.length()) <= width);
        assertEquals(first, 2, blocks.size());
        assertEquals(first, blocks.get(0).text);
        assertEquals(second, blocks.get(1).text);
        assertTrue(blocks.get(0).fits && blocks.get(1).fits);
        assertEquals(0, blocks.get(0).start);
        assertEquals(3000, blocks.get(0).end);
        assertEquals(3000, blocks.get(1).start);
        assertEquals(6000, blocks.get(1).end);
    }

    private static org.w3c.dom.Document readXml(String xml) {
        return CaptionXml.read(xml.getBytes(StandardCharsets.UTF_8));
    }

    private static org.w3c.dom.Document doc(String body) {
        return readXml("<timedtext format='3'><head/><body><w t='0' id='1'/>" + body + "</body></timedtext>");
    }

    @Test
    public void manualPositionsAreNotEligibleForDualReflow() {
        String window = "<timedtext format='3'><head><wp id='1' ah='10' av='10'/></head>"
                + "<body><w t='0' id='1'/>" + p(0, 4000, "hello") + "</body></timedtext>";
        var positioned = readXml(window);
        assertNotNull(StableCaptionBlockPolicy.parseSource(positioned));
        assertNull(StableCaptionBlockPolicy.parseManual(positioned));
        var inline = doc(p(0, 4000, "hello"));
        ((org.w3c.dom.Element) inline.getElementsByTagName("w").item(0)).setAttribute("wp", "1");
        assertNull(StableCaptionBlockPolicy.parseManual(inline));
    }

    private static StableCaptionBlockPolicy manual(String xml) {
        return StableCaptionBlockPolicy.parseManual(readXml(xml));
    }

    @Test public void standardBottomCenterManualWindowIsEligible() {
        String xml = "<timedtext format='3'><head><ws id='0'/><ws id='1' ju='2'/>"
                + "<wp id='0'/><wp id='1' ap='7' ah='50' av='100' rc='2' cc='40'/></head>"
                + "<body><w t='0' id='1' wp='1' ws='1'/>"
                + p(1000, 3000, "Normal caption.") + "</body></timedtext>";
        assertNotNull(manual(xml));
        assertNull(manual(xml.replace("ah='50'", "ah='10'")));
        assertNull(manual(xml.replace("ju='2'", "ju='0'")));
        assertNull(manual(xml.replace("ws='1'", "ws='9'")));
    }
    @Test public void manualWindowWithNonstandardGridStaysNative() {
        String xml = "<timedtext format='3'><head><wp id='1' ap='7' ah='50' av='100' rc='2' cc='40'/>"
                + "</head><body><w t='0' id='1' wp='1'/>"
                + p(1000, 1000, "One.") + "</body></timedtext>";
        for (String grid : List.of("rc='2' cc='40'", "rc='0' cc='0'", "")) {
            assertNotNull(grid, manual(xml.replace("rc='2' cc='40'", grid)));
        }
        for (String grid : List.of("rc='1' cc='40'", "rc='3' cc='40'", "rc='2' cc='12'",
                "rc='2' cc='80'", "rc='-1' cc='40'", "rc='2' cc='bad'")) {
            assertNull(grid, manual(xml.replace("rc='2' cc='40'", grid)));
        }
    }

    @Test public void manualAppendNewlineIsNotSilentlyDropped() {
        String body = p(1000, 1000, "One.")
                + "<p t='1500' d='500' w='1' a='1'>&#10;</p>"
                + p(2200, 1000, "Two.");
        assertNull(StableCaptionBlockPolicy.parseManual(doc(body)));
        // Keep the existing automatic source-wrap policy.
        assertNotNull(StableCaptionBlockPolicy.parseSource(doc(body)));
    }

    @Test public void manualOverlapsAndTimedKaraokeStayNative() {
        assertNull(StableCaptionBlockPolicy.parseManual(doc(p(1000, 3000, "one") + p(2000, 3000, "two"))));
        assertNull(StableCaptionBlockPolicy.parseManual(doc(p(1000, 3000, s(0, "one") + s(500, " two")))));
    }

    @Test public void longVideoCaptionClockDoesNotDiscardEarlierCues() {
        var document = doc(p(264000, 3000, "Earlier phrase.") + p(9000000, 3000, "Later phrase."));
        for (var policy : new StableCaptionBlockPolicy[]{StableCaptionBlockPolicy.parseManual(document), StableCaptionBlockPolicy.parseSource(document)}) {
            assertNotNull(policy);
            var blocks = policy.sourceBlocks("en");
            //noinspection DataFlowIssue
            assertEquals("Earlier phrase.", StableCaptionBlockPolicy.at(blocks, 265000).text);
            //noinspection DataFlowIssue
            assertEquals("Later phrase.", StableCaptionBlockPolicy.at(blocks, 9001000).text);
            assertEquals(9003000, blocks.get(1).end);
        }
    }
    @Test public void overflowingCaptionClockStaysNative() {
        String body = "<p t='9223372036854775000' d='3000' w='1'>Overflow.</p>";
        assertNull(StableCaptionBlockPolicy.parseManual(doc(body)));
        assertNull(StableCaptionBlockPolicy.parseSource(doc(body)));
    }

    @Test
    public void replansTimedWordsAcrossWidthAndMetricChangesWithoutChangingSourceClock() {
        String[] words = {"alpha ", "bravo ", "charlie ", "delta ", "echo ", "foxtrot."};
        StringBuilder segments = new StringBuilder();
        for (int i = 0; i < words.length; i++) segments.append(s(i * 1200, words[i]));
        var source = policy(p(0, 8400, segments.toString()));
        var providerSource = source.sourceBlocks("en");
        for (int glyphWidth : new int[]{1, 2, 3}) {
            int widestBlockCount = 0;
            for (int percent : new int[]{100, 80, 65, 50, 100}) {
                int limit = CaptionViewportPolicy.limitWindowWidth(68, 68, 8, percent) - 8;
                StableCaptionBlockPolicy.Measure metrics = (text, width) -> {
                    int capacity = Math.max(1, width / glyphWidth);
                    return new StableCaptionBlockPolicy.Lines(
                            (text.length() + capacity - 1) / capacity,
                            Math.min(capacity, text.length()) * glyphWidth);
                };
                var blocks = source.planDisplay(limit, limit, false, metrics);
                assertEquals(String.join("", words), String.join(" ", texts(blocks)));
                if (percent == 100) {
                    if (widestBlockCount == 0) widestBlockCount = blocks.size();
                    else assertEquals(widestBlockCount, blocks.size());
                } else if (percent == 50 && glyphWidth == 3) {
                    assertTrue(blocks.size() > widestBlockCount);
                }
                long end = 0;
                for (var block : blocks) {
                    assertTrue(block.fits);
                    assertTrue(block.layoutWidth > 0 && block.layoutWidth <= limit);
                    assertTrue(metrics.measure(block.text, block.layoutWidth).fits(block.layoutWidth));
                    assertEquals(0, block.start % 1200);
                    assertEquals(end, block.start);
                    end = block.end;
                }
                assertEquals(8400, end);
                for (var block : blocks.reversed()) {
                    assertSame(block, StableCaptionBlockPolicy.at(blocks, block.start));
                }
                assertSame(providerSource, source.sourceBlocks("en"));
            }
        }
    }

    @Test
    public void displayPlanPrefersCompletePhrasesAtRealSegmentBoundaries() {
        String sentence = "One short example is enough. Then we can compare the next result carefully.";
        String[] words = sentence.split("(?= )");
        StringBuilder segments = new StringBuilder();
        for (int i = 0; i < words.length; i++) segments.append(s(i * 360, words[i]));
        int duration = words.length * 360 + 280;
        int secondStart = 1000 + words.length * 360 + 650;
        var policy = policy(p(1000, duration, segments.toString())
                + p(secondStart, duration, segments.toString()));
        var providerPlan = policy.sourceBlocks("en");
        var display = policy.planDisplay(60, 33, true, StableCaptionBlockPolicyTest::measureDisplayText);
        assertEquals(List.of("One short example is enough.", "Then we can compare the next result carefully.",
                        "One short example is enough.", "Then we can compare the next result carefully."),
                texts(display));
        assertEquals(List.of(1000L, 2800L, (long) secondStart, secondStart + 1800L),
                display.stream().map(block -> block.start).toList());
        for (var block : display) {
            assertTrue(block.fits);
            assertTrue(block.end - block.start >= 1500);
            assertTrue(measureDisplayText(block.text, block.layoutWidth).fits(block.layoutWidth));
        }
        assertSame(providerPlan, policy.sourceBlocks("en"));
    }

    @Test
    public void anIsolatedSpeakerMarkerCannotEndAGeneratedPage() {
        var blocks = display(policy(p(0, 4200, s(0, "Ready?") + s(1600, " &gt;&gt;") + s(3200, " Absolutely."))), 80);
        assertEquals(List.of("Ready?", ">> Absolutely."), texts(blocks));
        var narrow = display(policy(p(0, 3200, s(0, "&gt;&gt;") + s(1400, " long reply"))), 5);
        assertFalse(narrow.getFirst().fits);
    }

    @Test
    public void rapidFragmentsRetainEveryWordOnSeeksAndWhenTheLayoutFails() {
        var policy = policy(p(0, 490, "one") + p(490, 530, " two") + p(1020, 610, " three")
                + p(1630, 640, " four") + p(2270, 640, " five") + p(2910, 1220, " six."));
        var at = List.of(0L, 490L, 1020L, 1630L, 2270L, 2910L, 4130L);
        var words = List.of("one", "two", "three", "four", "five", "six.");
        for (int cap : List.of(1, 10, 30)) {
            var pages = display(policy, cap);
            for (int row : List.of(5, 0, 4, 2, 1, 3)) {
                long start = at.get(row), end = at.get(row + 1);
                var active = StableCaptionBlockPolicy.at(pages, end - 1);
                assertNotNull(active);
                assertSame(active, StableCaptionBlockPolicy.at(pages, start));
                assertEquals(cap > 1, active.fits);
                if (active.fits) {
                    assertEquals(String.join(" ", words.subList(at.indexOf(active.start),
                            at.indexOf(active.end))), active.text);
                } else {
                    assertTrue(active.text.isEmpty());
                    assertEquals(start, policy.templateTime(end - 1));
                }
            }
        }
    }

    @Test
    public void rejectingEveryLayoutLeavesContinuousNativeCoverage() {
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < 16; i++) row.append(s(i * 225, " w" + i));
        var policy = policy(p(0, 3600, row.toString()) + p(3600, 3600, row.toString()));
        var pages = policy.planDisplay(30, 30, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(3, width));
        long end = 0;
        for (var page : pages) {
            assertFalse(page.fits);
            assertEquals(end, page.start);
            end = page.end;
        }
        assertEquals(7200, end);
    }

    @Test
    public void displayPlanMinimizesExposureShortfallAcrossAllSmallPartitions() {
        String[] words = {"I", "know", "the", "way", "home"};
        for (int spacing : List.of(575, 800, 1150)) {
            StringBuilder row = new StringBuilder();
            for (int i = 0; i < words.length; i++) row.append(s(i * spacing, " " + words[i]));
            var source = policy(p(0, words.length * spacing, row.toString()));
            for (int cap = 4; cap <= 15; cap++) {
                long best = Long.MAX_VALUE;
                for (int mask = 0; mask < 1 << (words.length - 1); mask++) {
                    int from = 0;
                    long total = 0;
                    for (int j = 1; j <= words.length; j++) {
                        if (j != words.length && (mask & 1 << (j - 1)) == 0) continue;
                        String text = String.join(" ", java.util.Arrays.copyOfRange(words, from, j));
                        if (text.length() > cap) { total = Long.MAX_VALUE; break; }
                        long deficit = Math.max(0, 1500 - (j - from) * spacing);
                        total += deficit * deficit;
                        from = j;
                    }
                    best = Math.min(best, total);
                }
                var result = source.planDisplay(cap, cap, true, (text, width) ->
                        new StableCaptionBlockPolicy.Lines(1, text.length()));
                assertTrue(result.stream().allMatch(b -> b.fits));
                assertEquals(String.join(" ", words),
                        String.join(" ", texts(result)));
                long actual = 0;
                for (var page : result) {
                    long deficit = Math.max(0, 1500 - (page.end - page.start));
                    actual += deficit * deficit;
                }
                assertEquals(best, actual);
            }
        }
    }

    @Test
    public void timedClosingMarksStayWithTheirWordsRegardlessOfSeekDirection() {
        var policy = policy(p(0, 3000, "Previous.") + p(1800, 3000, "Wait")
                + p(2800, 3500, s(0, ", ") + s(500, "let's go")) + p(4600, 2000, ".")
                + p(5800, 2500, "Next."));
        var source = policy.sourceBlocks("en", true);
        var blocks = policy.planDisplay(9, 9, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(1, text.length()));
        assertEquals(List.of("Previous.", "Wait,", "let's go.", "Next."),
                texts(blocks));
        for (long at : List.of(2800L, 5799L, 1800L, 3300L, 4599L)) {
            assertEquals(at < 3300 ? "Wait," : "let's go.", StableCaptionBlockPolicy.at(blocks, at).text);
        }
        assertSame(source, policy.sourceBlocks("en", true));
        assertEquals(4600, policy.templateTime(4650));
        assertEquals("Previous.", StableCaptionBlockPolicy.at(blocks, 1799).text);
        assertEquals("Next.", StableCaptionBlockPolicy.at(blocks, 5800).text);
    }

    @Test
    public void nativeHandoffDoesNotRestoreARetiredPeriod() {
        var policy = policy(p(366335, 3680, "kullanır")
                + p(367815, 4280, s(0, ".  ") + s(960, "Aşağıdaki ") + s(1920, "bağlantıdan"))
                + p(370015, 3880, s(0, "gelişmiş ") + s(1638, "başlatın"))
                + p(372095, 3640, s(0, ".  ") + s(1680, "Bu,"))
                + p(373895, 5120, "Kod Raporu'ydu."));
        // Reject both timed pieces in the following row so handback must survive
        // a native update at 371653, even when it is a separate fallback step.
        var pages = policy.planDisplay(22, 22, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(
                        text.contains("gelişmiş") || text.contains("başlatın") ? 3 : 1, text.length()));
        var previous = pages.subList(0, 2);
        assertEquals(List.of("kullanır.", "Aşağıdaki bağlantıdan"), texts(previous));
        var fallback = StableCaptionBlockPolicy.at(pages, 370015);
        assertFalse(fallback.fits);
        String line = ".  Aşağıdaki bağlantıdan";
        var last = previous.getLast();
        for (long time : List.of(370015L, 371653L, 372094L, 370249L)) {
            var current = StableCaptionBlockPolicy.at(pages, time);
            assertFalse(current.fits);
            int keep = policy.nativeSuffix(last, current, time, line);
            assertEquals("at " + time, last.text, line.substring(keep));
        }
        // Earlier pages, stale native windows and modified source rows cannot claim this prefix.
        assertEquals(0, policy.nativeSuffix(previous.getFirst(), fallback, 370015, line));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370014, line));
        assertEquals(0, policy.nativeSuffix(last, StableCaptionBlockPolicy.at(pages, 372095), 372095, line));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370015, last.text));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370015, ",  " + last.text));
        assertEquals(0, policy.nativeSuffix(last, fallback, 370015, line + " devam"));
    }

    @Test
    public void nativeHandoffRetainsTheSecondOccurrenceOfRepeatedWords() {
        var source = policy(p(0, 6200, s(0, "Go ") + s(1500, "Go"))
                + p(3000, 4200, "Continuation"));
        var pages = source.planDisplay(2, 2, true, (text, width) ->
                new StableCaptionBlockPolicy.Lines(1, text.length()));
        assertEquals(3, pages.size());
        var last = pages.get(1);
        var fallback = pages.getLast();
        assertTrue(last.fits);
        assertFalse(fallback.fits);
        String row = " Go Go ";
        assertEquals("Go ", row.substring(source.nativeSuffix(last, fallback, 3000, row)));
        assertEquals(0, source.nativeSuffix(last, fallback, 6200, row));
        assertEquals(0, source.nativeSuffix(fallback, last, 3000, row));
        assertEquals(0, source.nativeSuffix(last, fallback, 3000, "Go! Go"));
    }

    @Test public void aSplitCannotLeaveTwoRushedChangesAcrossTheNextGroup() {
        var source = policy(p(0, 6599, s(0, "ceviz, yabani tohum, ot falan topluyordu.")
                + s(2680, " Ayrıca avlanarak proteince daha zengin")
                + s(4640, " bir beslenme tarzı yakalayabiliyorlardı.")));
        var blocks = source.sourceBlocks("tr", true);
        assertEquals(2, blocks.size());
        assertEquals(4640, blocks.getFirst().end);
        assertEquals(4640, blocks.getLast().start);
    }

    @Test public void providerLimitCountsWordsAfterHostWrapsAndPreservesAnOversizedAtom() {
        for (String space : List.of(" ", "   ", "\t", "\r\n", " \n\n ")) {
            String exact = String.join(space, java.util.Collections.nCopies(15, "word"));
            var blocks = policy(p(0, 4000, s(0, exact)) + p(4100, 4000, s(0, exact + " extra")))
                    .sourceBlocks("en", false);
            assertEquals(2, blocks.size());
            assertTrue(blocks.getFirst().fits);
            assertFalse(blocks.getLast().fits);
            assertEquals("word ".repeat(15) + "extra", blocks.getLast().text);
            assertEquals(4100, blocks.getLast().start);
        }
    }
}
