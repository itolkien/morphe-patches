/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.text.Spannable;
import android.text.style.RelativeSizeSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class PublisherCaptionPolicyTest {
    private static byte[] input(String definitions, String cues) {
        return ("<timedtext format='3'><head>" + definitions + "</head><body>" + cues
                + "</body></timedtext>").getBytes(StandardCharsets.UTF_8);
    }

    private static String cue(String attrs, String text) {
        return "<p t=\"0\" d=\"1000\" " + attrs + ">" + text + "</p>";
    }

    @After public void clearParser() {
        PublisherCaptionPolicy.resetParsing();
    }

    private static boolean styled(String definitions, String cue) {
        var result = PublisherCaptionPolicy.capture(CaptionXml.read(input(definitions, cue)), false);
        assertNotEquals(PublisherCaptionPolicy.Authority.UNRESOLVED, result);
        boolean authored = result == PublisherCaptionPolicy.Authority.AUTHORED;
        assertEquals(authored, PublisherCaptionPolicy.isParsingProtectedTrack());
        return authored;
    }

    @Test public void neutralPenTransitionsAndNondefaultGridProtectTrack() {
        for (String attr : List.of("bo", "et")) {
            String end = attr.equals("bo") ? "192" : "4";
            String defs = "<pen id=\"1\" " + attr + "=\"0\"/><pen id=\"2\" " + attr + "=\"" + end + "\"/>";
            assertFalse(styled(defs, cue("p=\"1\"", "Plain")));
            assertTrue(styled(defs, cue("p=\"1\"", "First") + cue("p=\"2\"", "Second")));
        }
        assertFalse(styled("<pen id=\"1\" bo=\"192\"/><pen id=\"2\" bo=\"192\" fc=\"#FEFEFE\"/>",
                cue("p=\"1\"", "First") + cue("p=\"2\"", "Second")));
        assertTrue(styled("<wp id=\"1\" rc=\"3\" cc=\"12\"/>", cue("wp=\"1\"", "Grid")));
        assertFalse(styled("<wp id=\"1\" rc=\"2\" cc=\"40\"/><ws id=\"1\" sd=\"3\"/>", cue("wp=\"1\" ws=\"1\"", "Plain")));
    }

    @Test public void nativeScaleAndAppearanceUseBoundCuePolicy() {
        NativeCaptionFormatting.Cue protectedCue = new NativeCaptionFormatting.Cue() {
            public NativeCaptionFormatting.Style patch_getCaptionStyle() { return null; }
            public boolean patch_hasSameWindowRowPlacement(Object other) { return true; }
            public boolean patch_hasProtectedPublisherTrack() { return true; }
        };
        assertTrue(NativeCaptionFormatting.protects(protectedCue));
        assertFalse(NativeCaptionFormatting.protects(null));
        assertFalse(NativeCaptionFormatting.protects(new Object()));
        assertSame(CaptionAppearanceStyle.DEFAULT, NativeCaptionFormatting.forCue(protectedCue));
        for (int percentage : new int[]{50, 100, 150, 200}) {
            assertEquals(40f, PublisherCaptionPolicy.scale(40, percentage, true), 0f);
            assertEquals(40f * percentage / 100f, PublisherCaptionPolicy.scale(40, percentage, false), 0f);
        }
    }

    private static final String LAYER_STYLES = """
            <wp id="7" ap="4" ah="20" av="40"/>
            <wp id="18" ap="7" ah="50" av="90"/>
            <ws id="1" ju="2" pd="0" sd="0" wfo="0"/>
            <pen id="1" fc="#FEFEFE" fo="254" bo="155" bc="#000000" et="4" ec="#FF0000"/>
            <pen id="2" fc="#FEFEFE" fo="254" bo="0" et="3" ec="#00FF00"/>
            <pen id="9" fc="#A0AAB4" fo="0" bo="0"/>
            """;

    private static String layer(int time, int pen) {
        return "<p t=\"" + time + "\" d=\"100\" wp=\"7\" ws=\"1\"><s p=\"9\">&#8203;</s>&#8203;<s p=\""
                + pen + "\">Layered text</s><s p=\"9\">&#8203;</s></p>";
    }

    @Test
    public void parserPreservesOriginalBytesWhenAnotherUsedDefinitionIsUnresolved() throws Exception {
        String layers = layer(100, 1) + layer(100, 2);
        for (String use : List.of("", "wp='18' ws='1' p='99'", "wp='99' ws='1' p='1'",
                "wp='18' ws='99' p='1'")) {
            String extra = use.isEmpty() ? "" : "<p t='400' d='100' " + use + ">Keep</p>";
            byte[] original = input(LAYER_STYLES, layers + extra);
            try (var stream = TranslatedCaptionPensPatch.repairInput(
                    new ByteArrayInputStream(original), false, true)) {
                assertEquals(use, !use.isEmpty(), Arrays.equals(original, stream.readAllBytes()));
                assertTrue(PublisherCaptionPolicy.isParsingProtectedTrack());
            } finally {
                PublisherCaptionPolicy.resetParsing();
            }
        }
    }

    // Same shape as the captured authored event, with independent text and identifiers.
    private static final String DARK_STYLES = """
            <pen id="1" fc="#A0AAB4" fo="0" bo="0" sz="43"/>
            <pen id="2" fc="#343434" fo="254" bc="#F6F5F6" bo="254" sz="43" fs="3"/>
            <pen id="3" fc="#FFFFFF" fo="0" bo="0" sz="43" fs="3"/>
            <wp id="8" ap="7" ah="50" av="98"/><ws id="1" ju="2" pd="0" sd="0"/>
            """;
    private static final String ORIGINAL = """
            <p t="100" d="300" wp="8" ws="1"><s p="1">&#8203;</s><s>&#8203;</s><s p="2">Dark text</s><s p="1">&#8203;</s></p>
            """;
    private static final String COPY = ORIGINAL.replace("p=\"2\"", "p=\"3\"");

    @Test
    public void onlyTheSamplerReadsTheVisibleRecordInBothSeekDirections() {
        var document = CaptionXml.read(input(DARK_STYLES, ORIGINAL + COPY));
        var visible = new String("identical cue characters");
        var transparent = new String("identical cue characters");
        var text = new ArrayList<>(List.of(visible, transparent));
        var starts = List.of(100L, 100L);
        var ends = List.of(400L, 400L);
        assertEquals(Map.of(8, List.of(new DarkTextCaptionPair.Interval(100, 400))),
                DarkTextCaptionPair.read(document));
        try {
            DarkTextCaptionPair.capture(document);
            DarkTextCaptionPair.bind(8, starts, ends, text);
            DarkTextCaptionPair.finish();
            for (int sampledIndex : new int[] {0, 1, 1, 0, 1}) {
                assertSame(visible, DarkTextCaptionPair.sampleText(text, sampledIndex));
            }
            assertSame(transparent, text.get(1));
            assertSame(transparent, DarkTextCaptionPair.sampleText(new ArrayList<>(text), 1));
        } finally {
            DarkTextCaptionPair.finish();
        }
    }

    private record Entry(Object span, int start, int end, int flags) {}

    private static Object pen(int size) {
        return Proxy.newProxyInstance(PublisherCaptionPolicyTest.class.getClassLoader(),
                new Class<?>[]{NativeCaptionFormatting.Pen.class}, (proxy, method, args) -> {
                    assertEquals("patch_getCaptionSize", method.getName());
                    return size;
                });
    }

    private static Spannable text(List<Entry> spans) {
        return (Spannable) Proxy.newProxyInstance(PublisherCaptionPolicyTest.class.getClassLoader(),
                new Class<?>[]{Spannable.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "length" -> 10;
                    case "getSpans" -> {
                        Class<?> type = (Class<?>) args[2];
                        Object[] result = spans.stream().map(Entry::span).filter(type::isInstance).toArray();
                        Object array = Array.newInstance(type, result.length);
                        System.arraycopy(result, 0, array, 0, result.length);
                        yield array;
                    }
                    case "getSpanStart" -> spans.stream().filter(e -> e.span == args[0]).findFirst().orElseThrow().start;
                    case "getSpanEnd" -> spans.stream().filter(e -> e.span == args[0]).findFirst().orElseThrow().end;
                    case "getSpanFlags" -> spans.stream().filter(e -> e.span == args[0]).findFirst().orElseThrow().flags;
                    case "removeSpan" -> { spans.removeIf(e -> e.span == args[0]); yield null; }
                    case "setSpan" -> { spans.add(new Entry(args[0], (int) args[1], (int) args[2], (int) args[3])); yield null; }
                    default -> throw new AssertionError(method.getName());
                });
    }

    @Test public void preservesScriptOffsetsAfterCorrectedSize() {
        for (int offset : new int[]{0, 2}) {
            List<Entry> spans = new ArrayList<>(List.of(new Entry(new RelativeSizeSpan(0.2f), 0, 10, 33)));
            Spannable text = text(spans);
            NativeCaptionFormatting.applyPublisherSize(text, pen(20));
            TranslatedCaptionPensPatch.applyScriptOffsetToRange(text, 0, 10, offset);
            assertEquals(2, spans.size());
            assertEquals(RelativeSizeSpan.class, spans.get(0).span.getClass());
            assertEquals(offset == 0 ? SubscriptSpan.class : SuperscriptSpan.class, spans.get(1).span.getClass());
        }
    }
}
