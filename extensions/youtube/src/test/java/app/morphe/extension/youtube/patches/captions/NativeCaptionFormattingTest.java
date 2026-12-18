/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.*;
import static org.junit.Assert.*;

import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.xml.sax.helpers.AttributesImpl;

import java.text.BreakIterator;
import java.util.Locale;

public class NativeCaptionFormattingTest {
    @Test
    public void recognizesOnlyDotDelimitedMonospaceAnimationPadding() {
        String fragment = "\u200b\u200b\u200b \u200b.\u00a0\u00a0\u00a0\u00a0ABCDE"
                + "\u00a0".repeat(21) + ".\u200b \u200b\u200b";
        assertTrue(isPaddedMonospaceFragment(fragment));
        assertTrue(isPaddedMonospaceFragment(".\u00a0\u00a0AB\u00a0\u00a0."));
        for (String ordinary : java.util.List.of("A\u00a0B", "A\u00a0\u00a0B",
                ".  ABC  .", ".\u00a0AB\u00a0\u00a0.",
                ".\u00a0\u00a0\u00a0\u00a0\u00a0.", ".\u00a0\u00a0AB\nCD\u00a0\u00a0.",
                ".\u00a0\u00a0日本語\u00a0\u00a0.", ".\u00a0\u00a0" + "A".repeat(256) + "\u00a0\u00a0.")) {
            assertFalse(ordinary, isPaddedMonospaceFragment(ordinary));
        }
    }

    private record Styles(Integer patch_getLineColor, Integer patch_getLineOpacity,
                          WindowStyle patch_getPublisherWindowStyle) implements Style {}

    private record NativeCue(Style patch_getCaptionStyle, CharSequence patch_getOriginalCaptionVisible,
                             CharSequence patch_getOriginalCaptionFull, int rowAnchor,
                             boolean scrolling, int publisherHorizontalPercent) implements Cue, StableCaptionBlocks.Cue {
        NativeCue(Style style, CharSequence visible, CharSequence full, int rowAnchor, boolean scrolling) {
            this(style, visible, full, rowAnchor, scrolling, -1);
        }
        NativeCue(Style style, CharSequence visible, CharSequence full) { this(style, visible, full, 2, false); }
        @Override public boolean patch_hasPublisherPlacement() { return publisherHorizontalPercent >= 0; }
        @Override public int patch_getPublisherHorizontalPercent() { return publisherHorizontalPercent; }
        NativeCue(Style style) { this(style, "", ""); }
        @Override public boolean patch_hasSameWindowRowPlacement(Object other) {
            return other instanceof NativeCue cue && (cue.rowAnchor & 7) == (rowAnchor & 7)
                    && cue.scrolling == scrolling;
        }
        @Override public int patch_getCaptionId() { return 0; }
        @Override public boolean patch_isCaptionVisible() { return true; }
        @Override public StableCaptionBlocks.Frame patch_getBlockFrame() { return null; }
        @Override public Object patch_copyBlockFrame(StableCaptionBlocks.Frame frame) {
            throw new UnsupportedOperationException();
        }
    }

    private static Window showing(Object cue) {
        return new Window() {
            @Override public Object patch_getStyledCue() { return cue; }
            @Override public int patch_getUserLineColor() { return 0; }
            @Override public int patch_getUserWindowColor() { return 0; }
            @Override public void patch_setUserWindowColor(int color) {}
        };
    }

    @Test
    public void richOutlineForegroundKeepsSourceAlphaAndHonorsExplicitUserColor() {
        var defaults = CaptionAppearanceStyle.DEFAULT;
        var profile = defaults.with(CaptionAppearanceStyle.Field.TEXT_OPACITY, 5);
        assertEquals(Integer.valueOf(0x00FF0000), resolveOutlineForeground(0x00FF0000, profile));
        assertEquals(Integer.valueOf(0x28FF0000), resolveOutlineForeground(0x28FF0000, profile));
        assertEquals(Integer.valueOf(0x80FF0000), resolveOutlineForeground(0xFEFF0000, profile));
        assertEquals(Integer.valueOf(0xFEFF0000), resolveOutlineForeground(0xFEFF0000, defaults));
        assertNull(resolveOutlineForeground(null, profile));
    }

    @Test
    public void equalTextRebindsOnAuthoredStyleChangesAndResets() {
        Cue defaultStyle = new NativeCue(null);
        Cue color = new NativeCue(new Styles(0xB08D2743, null, null));
        Cue sameColor = new NativeCue(new Styles(0xB08D2743, null, null));
        Cue alpha = new NativeCue(new Styles(null, 72, null));
        WindowStyle left = readWindowStyle(attributes("ju", "0", "wfo", "160"), null);
        Cue window = new NativeCue(new Styles(null, null, left));

        assertFalse(canReuseCue(true, showing(defaultStyle), color));
        assertTrue(canReuseCue(true, showing(color), sameColor));
        assertFalse(canReuseCue(true, showing(color), alpha));
        assertFalse(canReuseCue(true, showing(alpha), defaultStyle));
        assertFalse(canReuseCue(true, showing(defaultStyle), window));
        assertFalse(canReuseCue(false, showing(color), sameColor));
        assertEquals(0xB08D2743, resolveLineBackground(0xCC151515, color));
        assertEquals(0x48151515, resolveLineBackground(0xCC151515, alpha));
        assertEquals(0xCC151515, resolveLineBackground(0xCC151515, defaultStyle));
    }

    // Model span-sensitive CharSequence equality without calling Android framework stubs in JVM tests.
    private record StyledMeasurementText(String text, int style) implements CharSequence {
        @Override public int length() { return text.length(); }
        @Override public char charAt(int index) { return text.charAt(index); }
        @Override public CharSequence subSequence(int start, int end) {
            return new StyledMeasurementText(text.substring(start, end), style);
        }
        @Override public String toString() { return text; }
    }

    @Test
    public void karaokeRebindsWhenOnlyTheHighlightBoundaryMovesInEitherDirection() throws Exception {
        try (var source = getClass().getResourceAsStream("/captions/karaoke-timed-excerpt.ytt")) {
            assertNotNull(source);
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(source);
            var paragraphs = document.getElementsByTagName("p");
            Element before = (Element) paragraphs.item(1);
            Element after = (Element) paragraphs.item(2);
            long boundary = Long.parseLong(after.getAttribute("t"));
            String text = revealText(before, boundary - 1);
            assertEquals(text, revealText(after, boundary));
            assertEquals("", revealText(before, boundary));

            Element firstHighlight = (Element) before.getElementsByTagName("s").item(1);
            Element nextHighlight = (Element) after.getElementsByTagName("s").item(1);
            int first = firstHighlight.getTextContent().length();
            int next = nextHighlight.getTextContent().length();
            assertTrue(next > first);

            var visible = new StyledMeasurementText(text, first);
            var early = new NativeCue(null, visible, new StyledMeasurementText(text, first));
            var late = new NativeCue(null, visible, new StyledMeasurementText(text, next));
            assertFalse(canReuseCue(true, showing(early), late));
            assertFalse(canReuseCue(true, showing(late), early));
            assertTrue(canReuseCue(true, showing(late),
                    new NativeCue(null, visible, new StyledMeasurementText(text, next))));
            assertTrue(canReuseCue(true, showing(late), late));
        }
    }

    // Sample the original markup at the fixture's boundary. In production YouTube supplies
    // the visible and full strings from its native sampler.
    private static String revealText(Element paragraph, long mediaTime) {
        long start = Long.parseLong(paragraph.getAttribute("t"));
        if (mediaTime < start || mediaTime >= start + Long.parseLong(paragraph.getAttribute("d"))) return "";
        var text = new StringBuilder();
        for (var node = paragraph.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element segment && segment.hasAttribute("t")
                    && mediaTime < start + Long.parseLong(segment.getAttribute("t"))) break;
            text.append(node.getTextContent());
        }
        return text.toString();
    }

    @Test
    public void authoredAnimationStepsKeepTheirSourceBoundariesAndPenAttributes() throws Exception {
        for (String name : new String[]{"Move", "Shake", "Fade", "Transform"}) {
            try (var input = getClass().getResourceAsStream("/captions/animation/" + name + ".ytt")) {
                assertNotNull(name, input);
                var document = CaptionXml.read(input.readAllBytes());
                assertNotNull(name, document);
                var paragraphs = document.getElementsByTagName("p");
                for (int i = 0; i < paragraphs.getLength(); i += 2) {
                    Element before = (Element) paragraphs.item(i);
                    Element after = (Element) paragraphs.item(i + 1);
                    long boundary = Long.parseLong(after.getAttribute("t"));
                    assertEquals(name, boundary, Long.parseLong(before.getAttribute("t"))
                            + Long.parseLong(before.getAttribute("d")));
                    assertEquals(name, before.getTextContent(), after.getTextContent());
                    assertEquals(name, before.getAttribute("ws"), after.getAttribute("ws"));
                    assertEquals(name, before.getTextContent(), revealText(before, boundary - 1));
                    assertEquals(name, "", revealText(before, boundary));
                    assertEquals(name, after.getTextContent(), revealText(after, boundary));

                    var first = (Element) before.getElementsByTagName("s").item(1);
                    var next = (Element) after.getElementsByTagName("s").item(1);
                    boolean move = name.equals("Move") || name.equals("Shake");
                    if (move) {
                        assertEquals(name, 117L, boundary);
                        assertNotEquals(name, before.getAttribute("wp"), after.getAttribute("wp"));
                        assertEquals(name, first.getAttribute("p"), next.getAttribute("p"));
                    } else {
                        assertEquals(name, before.getAttribute("wp"), after.getAttribute("wp"));
                        assertNotEquals(name, first.getAttribute("p"), next.getAttribute("p"));
                        String attribute = name.equals("Fade") ? "fo" : i == 0 ? "fc" : "sz";
                        assertEquals(name, name.equals("Fade") ? 117L : i == 0 ? 50L : 10127L, boundary);
                        assertEquals(name, name.equals("Fade") ? "21" : i == 0 ? "#FEFEFE" : "114",
                                penAttribute(document.getDocumentElement(), first, attribute));
                        assertEquals(name, name.equals("Fade") ? "38" : i == 0 ? "#FFFBFB" : "124",
                                penAttribute(document.getDocumentElement(), next, attribute));
                    }
                }
            }
        }
    }

    private static String penAttribute(Element document, Element segment, String attribute) {
        var pens = document.getElementsByTagName("pen");
        for (int i = 0; i < pens.getLength(); i++) {
            Element pen = (Element) pens.item(i);
            if (pen.getAttribute("id").equals(segment.getAttribute("p"))) return pen.getAttribute(attribute);
        }
        throw new AssertionError("Missing pen " + segment.getAttribute("p"));
    }

    @Test
    public void readsExplicitWindowAttributesAndKeepsInheritedValues() {
        assertNull(readWindowStyle(attributes(), null));
        WindowStyle inherited = readWindowStyle(attributes(
                "ju", "1", "pd", "1", "wfc", "1122867", "wfo", "96", "wbt", "1", "wbc", "16711935"), null);
        WindowStyle override = readWindowStyle(attributes("ju", "0", "pd", "0", "wfo", "0"), inherited);
        assertEquals(new WindowStyle(1, true, 0x112233, 96, 1, 0xFF00FF), inherited);
        assertEquals(new WindowStyle(0, false, 0x112233, 0, 1, 0xFF00FF), override);
        assertEquals(3, rowAlignment(inherited));
        assertEquals(1, rowAlignment(override));
        assertEquals(2, rowAlignment(readWindowStyle(attributes("ju", "2"), null)));
        assertEquals(0, rowAlignment(readWindowStyle(attributes("pd", "2"), null)));
        assertNull(readWindowStyle(attributes("ju", "9", "wfc", "-1", "wfo", "256", "wbt", "7"), null));
    }

    @Test
    public void resolvesDefaultAndExplicitPublisherEdgeAlphaSeparately() {
        for (int opacity : new int[]{0, 1, 40, 127, 254, 255}) {
            assertEquals((opacity << 24) | 0x222222, publisherEdgeColor(null, opacity));
            assertEquals((opacity == 0 ? 0 : 0xFF000000) | 0x123456,
                    publisherEdgeColor(0x123456, opacity));
            for (int edge = 1; edge <= 4; edge++) {
                String type = Integer.toString(edge), alpha = Integer.toString(opacity);
                assertEquals(String.format(Locale.ROOT, "#%08X", (opacity << 24) | 0x222222),
                        readPublisherEdgeColor(attributes("et", type, "fo", alpha)));
                assertEquals(String.format(Locale.ROOT, "#%08X",
                                (opacity == 0 ? 0 : 0xFF000000) | 0x123456),
                        readPublisherEdgeColor(attributes("et", type, "ec", "#123456", "fo", alpha)));
            }
        }
        assertEquals("#FF222222", readPublisherEdgeColor(attributes("et", "1")));
        assertEquals("#FF000000", readPublisherEdgeColor(attributes("et", "3", "ec", "#000000", "fo", "127")));
        assertNull(readPublisherEdgeColor(attributes("et", "0", "ec", "#000000")));
        assertNull(readPublisherEdgeColor(attributes("et", "5")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "ec", "#GGGGGG")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "fo", "256")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "fo", "-1")));
        assertNull(readPublisherEdgeColor(attributes("et", "4", "p", "2")));
    }

    @Test
    public void readsHexWindowColorsWithoutLosingInheritance() {
        WindowStyle base = readWindowStyle(attributes("wfc", "#123aBC", "wfo", "127",
                "wbt", "1", "wbc", "#000000"), null);
        assertEquals(Integer.valueOf(0x123ABC), base.fillColor());
        assertEquals(Integer.valueOf(0), base.borderColor());
        assertEquals(0x7F123ABC, resolveWindowFill(base, 0));
        for (String invalid : new String[] {"#abc", "#+12345", "#12345678", "#GG1234", "-1"}) {
            WindowStyle inherited = readWindowStyle(attributes("wfc", invalid, "wbc", invalid), base);
            assertEquals(base.fillColor(), inherited.fillColor());
            assertEquals(base.borderColor(), inherited.borderColor());
        }
        assertNull(readWindowStyle(attributes("wfc", "#invalid"), null));
        WindowStyle override = readWindowStyle(attributes("wfc", "#000000", "wfo", "0"), base);
        assertEquals(0, resolveWindowFill(override, 0));
        assertEquals(Integer.valueOf(0x123ABC), readWindowStyle(
                attributes("wfc", "1194684"), null).fillColor());
    }

    @Test
    public void authoredJustificationUsesPhysicalSidesInBothDirections() {
        var center = android.text.Layout.Alignment.ALIGN_CENTER;
        var normal = android.text.Layout.Alignment.ALIGN_NORMAL;
        var opposite = android.text.Layout.Alignment.ALIGN_OPPOSITE;
        assertEquals(normal, publisherLayoutAlignment(readWindowStyle(attributes("ju", "0"), null), center));
        assertEquals(opposite, publisherLayoutAlignment(readWindowStyle(attributes("ju", "1"), null), center));
        assertEquals(opposite, publisherLayoutAlignment(readWindowStyle(attributes("ju", "0", "pd", "1"), null), center));
        assertEquals(normal, publisherLayoutAlignment(readWindowStyle(attributes("ju", "1", "pd", "1"), null), center));
        assertEquals(center, publisherLayoutAlignment(readWindowStyle(attributes("ju", "2"), null), normal));
        assertEquals(opposite, publisherLayoutAlignment(readWindowStyle(attributes("pd", "1"), null), opposite));
    }

    @Test
    public void legacyRestorePreservesPlainCharSequences() {
        String immutable = "Unstyled captions";
        CharSequence mutable = new StringBuilder(immutable);
        assertSame(immutable, LegacyCaptionPen.restore(immutable));
        assertSame(mutable, LegacyCaptionPen.restore(mutable));
    }

    @Test
    public void legacyEmphasisClosesTagsInReverseOrder() {
        assertEquals("<b><u>", legacyEmphasis(true, true, false));
        assertEquals("</u></b>", legacyEmphasis(true, true, true));
        assertEquals("", legacyEmphasis(false, false, false));
        assertEquals("</u>", legacyEmphasis(false, true, true));
    }

    @Test
    public void legacyPenMarkupPreservesForegroundOpacityAndOtherStyles() {
        for (LegacyCaptionPen.Style style : new LegacyCaptionPen.Style[]{
                new LegacyCaptionPen.Style(null, -1, 2, 0, 0, 0, 0),
                new LegacyCaptionPen.Style(new SegmentBackground(-1, 0), 0, 0, 1, 0, 0, 0),
                new LegacyCaptionPen.Style(new SegmentBackground(0x123456, -1),
                        128, 7, 2, 4, 0x80445566, 0)}) {
            String tag = LegacyCaptionPen.tag(style);
            assertEquals(style, LegacyCaptionPen.parse(tag));
            assertNull(LegacyCaptionPen.parse(tag + "0"));
        }
        assertNull(LegacyCaptionPen.parse("font"));
        assertEquals(0, readLegacyForegroundOpacity(attributes()));
        assertEquals(1, readLegacyForegroundOpacity(attributes("fo", "0")));
        assertEquals(256, readLegacyForegroundOpacity(attributes("fo", "255")));
        assertEquals(0, readLegacyForegroundOpacity(attributes("fo", "256")));
    }

    @Test
    public void legacyOutlineNeedsAWholeWordWithCompatibleDirection() {
        var breaks = BreakIterator.getLineInstance(Locale.ROOT);
        assertTrue(isWholeLegacyOutlineWord("x AβЖ2\ny", 2, 6, breaks));
        assertFalse(isWholeLegacyOutlineWord("x AβЖ2\ny", 2, 4, breaks));
        assertFalse(isWholeLegacyOutlineWord("x AβЖ2\ny", 4, 6, breaks));
        assertFalse(isWholeLegacyOutlineWord("x Aא2\ny", 2, 5, breaks));
        assertFalse(isWholeLegacyOutlineWord("x A\u2067B\u2069\ny", 2, 6, breaks));
        assertFalse(isWholeLegacyOutlineWord("x A東京\ny", 2, 5, breaks));
    }

    @Test
    public void legacyOutlineLeavesLeadingZeroWidthBreakOutsideTheSpan() {
        String text = " \u200bhello world";
        int start = legacyOutlineWordStart(text, 1, 7);
        assertEquals(2, start);
        assertTrue(isWholeLegacyOutlineWord(text, start, 7, BreakIterator.getLineInstance(Locale.ROOT)));
        assertEquals(3, legacyOutlineWordStart("\u200b\u200b\u200b", 0, 3));
        assertEquals(0, legacyOutlineWordStart("a\u200bb", 0, 3));
        assertFalse(isWholeLegacyOutlineWord("x \u200bA東京\ny", 3, 6,
                BreakIterator.getLineInstance(Locale.ROOT)));
    }

    @Test
    public void segmentBackgroundKeepsExplicitTransparencyAndInheritedColor() {
        SegmentBackground red = readSegmentBackground(attributes("bc", "#FF0000", "bo", "128"), null);
        SegmentBackground inherited = readSegmentBackground(attributes("bo", "64"), red);
        SegmentBackground clear = readSegmentBackground(attributes("bo", "0"), inherited);
        SegmentBackground alphaOnly = readSegmentBackground(attributes("bo", "80"), null);
        int defaultColor = 0xFF151515;

        assertEquals(0x80FF0000, red.resolve(defaultColor));
        assertEquals(0x40FF0000, inherited.resolve(defaultColor));
        assertEquals(0x00FF0000, clear.resolve(defaultColor));
        assertEquals(0x50151515, alphaOnly.resolve(defaultColor));
        assertEquals(0xFF0000FF, readSegmentBackground(attributes("bc", "#0000FF"), null).resolve(defaultColor));
        assertSame(red, readSegmentBackground(attributes("bc", "bogus", "bo", "256"), red));
        assertNull(readSegmentBackground(attributes(), null));
    }

    @Test
    public void explicitDefaultCoordinatesStillBelongToPublisher() {
        assertFalse(readPublisherPlacement(attributes("id", "1"), false));
        assertTrue(readPublisherPlacement(attributes("ap", "7", "ah", "50", "av", "95"), false));
        assertTrue(readPublisherPlacement(attributes("id", "2"), true));
        assertFalse(readPublisherPlacement(attributes("ah", "101", "ap", "9", "av", "-1"), false));
    }

    @Test
    public void legacyRelativeSizePrecedesScriptBaselineMeasurement() {
        var spans = new java.util.ArrayList<String>();
        var text = (android.text.Spannable) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{android.text.Spannable.class},
                (proxy, method, args) -> {
                    assertEquals("setSpan", method.getName());
                    spans.add(args[0].getClass().getSimpleName());
                    return null;
                });
        for (int offset : new int[]{0, 2}) {
            spans.clear();
            applyLegacyPen(text, 0, 2, new LegacyCaptionPen.Style(null, -1, 0, offset, 0, 0, 0, 0, 300, false));
            assertEquals(java.util.List.of("LegacySize", offset == 0 ? "SubscriptSpan" : "SuperscriptSpan"), spans);
        }
    }

    @Test
    public void legacySizeMarkerRoundTripsAndMatchesWebScale() {
        for (int packed : new int[]{0, 1}) {
            for (int size : new int[]{0, 30, 100, 300, Integer.MAX_VALUE}) {
                var style = new LegacyCaptionPen.Style(null, 0, 3, 2, 3, 0xFFABCDEF, 1, packed, size, false);
                assertEquals(style, LegacyCaptionPen.parse(LegacyCaptionPen.tag(style)));
            }
        }
        assertEquals(0.75f, publisherSizeScale(0), 0f);
        assertEquals(0.825f, publisherSizeScale(30), 0f);
        assertEquals(1f, publisherSizeScale(100), 0f);
        assertEquals(1.50f, publisherSizeScale(300), 0f);
        var small = new LegacyCaptionPen.Style(null, -1, 0, 1, 3, 0, 0, 0, 30, false);
        var large = new LegacyCaptionPen.Style(null, -1, 0, 1, 3, 0, 0, 0, 300, false);
        assertFalse(LegacyCaptionPen.canJoinOutline(small, 5, large, 5));
        assertTrue(LegacyCaptionPen.canJoinOutline(small, 5, small, 5));
    }

    @Test
    public void backgroundsNeverPromoteUndeclaredTransparentRgb() {
        var random = new java.util.Random(45763354L);
        for (int i = 1; i <= 255; i++) {
            int hidden = 1 + random.nextInt(0xFFFFFF);
            int visible = hidden | 0x01000000;
            var alpha = new NativeCue(new Styles(null, i, null));
            int paint = hidden | (i << 24);
            assertEquals(i << 24, resolveLineBackground(hidden, alpha));
            assertEquals(i << 24, correctSolidLine(paint, hidden, alpha));
            assertEquals(paint, correctSolidLine(paint, hidden, new NativeCue(new Styles(paint, i, null))));
            assertEquals(paint, correctSolidLine(paint, hidden, new NativeCue(new Styles(null, i - 1, null))));
            assertEquals(i << 24, new SegmentBackground(-1, i).resolve(hidden));
            assertEquals(i << 24 | hidden, new SegmentBackground(hidden, i).resolve(0));
            assertEquals(i << 24 | hidden, resolveLineBackground(visible, alpha));
            var style = CaptionAppearanceStyle.DEFAULT.with(CaptionAppearanceStyle.Field.WINDOW_OPACITY, 5);
            assertEquals(0x80000000, style.windowColor(hidden));
            assertEquals(0x80000000 | hidden, style.windowColor(visible));
            assertEquals(hidden, style.foregroundColor(hidden));
        }
    }

    @Test
    public void unsupportedWindowBordersKeepFillAndSuppressTheInheritedStroke() {
        WindowStyle inherited = readWindowStyle(attributes(
                "wbt", "1", "wbc", "2814700", "wfc", "13379691", "wfo", "96"), null);
        WindowStyle noBorder = readWindowStyle(attributes("wbt", "0"), inherited);

        assertEquals(1, inherited.border());
        assertEquals(0, noBorder.border());
        assertEquals(inherited.fillColor(), noBorder.fillColor());
        assertEquals(inherited.fillOpacity(), noBorder.fillOpacity());
        assertEquals(inherited, readWindowStyle(attributes(), inherited));
        for (String type : new String[]{"2", "3", "4", "5", "6", "7", "2147483647"}) {
            assertNull(type, readWindowStyle(attributes("wbt", type), null));
            assertEquals(type, noBorder, readWindowStyle(attributes("wbt", type), inherited));
        }
    }

    private static AttributesImpl attributes(String... values) {
        AttributesImpl attrs = new AttributesImpl();
        for (int i = 0; i < values.length; i += 2) {
            String name = values[i];
            attrs.addAttribute("", name, name, "CDATA", values[i + 1]);
        }
        return attrs;
    }
}
