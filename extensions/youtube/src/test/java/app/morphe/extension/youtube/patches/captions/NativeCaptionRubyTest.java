/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.NativeCaptionRuby.findGroup;
import static app.morphe.extension.youtube.patches.captions.NativeCaptionRuby.isComplete;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.xml.sax.helpers.AttributesImpl;

import java.util.List;

import app.morphe.extension.youtube.patches.captions.NativeCaptionRuby.Group;
import app.morphe.extension.youtube.patches.captions.NativeCaptionRuby.RoleRun;

public class NativeCaptionRubyTest {

    @Test
    public void legacyPenPreservesRolesFromTheYtSubConverterRubyGolden() {
        // Ruby.ytt: base text "Ru" with a katakana reading and rb=4, and the ytruby2 example with rb=5.
        for (int readingRole : new int[]{4, 5}) {
            int[] roles = {1, 2, readingRole, 2};
            for (int i = 0; i < roles.length; i++) {
                var attributes = new AttributesImpl();
                attributes.addAttribute("", "rb", "rb", "CDATA", Integer.toString(roles[i]));
                int role = NativeCaptionFormatting.readRubyPart(attributes, 0);
                var pen = new LegacyCaptionPen.Style(null, -1, 0, 1, 0, 0, role);
                assertFalse(pen.isDefault());
                roles[i] = LegacyCaptionPen.parse(LegacyCaptionPen.tag(pen)).ruby();
            }
            assertEquals(readingRole, roles[2]);
            assertTrue(isComplete(roles[0], roles[1], roles[2], roles[3],
                    readingRole == 4 ? "Ru" : "\\ytruby2", "(", readingRole == 4 ? "ル" : "ルビ", ")"));
        }

        var styledReading = new LegacyCaptionPen.Style(new NativeCaptionFormatting.SegmentBackground(-1, 0),
                254, 7, 1, 4, 0xFF000000, 5);
        assertEquals(styledReading, LegacyCaptionPen.parse(LegacyCaptionPen.tag(styledReading)));
        var unsupported = new LegacyCaptionPen.Style(null, -1, 0, 1, 0, 0, 3);
        assertNull(LegacyCaptionPen.parse(LegacyCaptionPen.tag(unsupported)));

        var outline = new LegacyCaptionPen.Style(null, -1, 0, 1, 3, 0xFF000000, 1);
        assertFalse(LegacyCaptionPen.canJoinOutline(outline, 2, outline, 2));
    }

    @Test
    public void webAlternateReadingRolesSurviveBothPenPaths() {
        var reserved = new AttributesImpl();
        reserved.addAttribute("", "rb", "rb", "CDATA", "3");
        assertFalse(NativeCaptionRuby.isPart(NativeCaptionFormatting.readRubyPart(reserved, 4)));
        for (int alternate : new int[]{6, 7}) {
            var attrs = new AttributesImpl();
            attrs.addAttribute("", "rb", "rb", "CDATA", Integer.toString(alternate));
            int role = NativeCaptionFormatting.readRubyPart(attrs, 0);
            assertEquals(alternate == 6 ? 5 : 4, role);
            var pen = new LegacyCaptionPen.Style(null, -1, 0, 1, 0, 0, role);
            int restored = LegacyCaptionPen.parse(LegacyCaptionPen.tag(pen)).ruby();
            var group = findGroup("字(じ)", List.of(new RoleRun(1, 0, 1),
                    new RoleRun(2, 1, 2), new RoleRun(restored, 2, 3), new RoleRun(2, 3, 4)), 0);
            assertEquals(alternate == 6, group.below());
        }
    }

    @Test
    public void basePensCanCarryTheSeparatorBetweenIndependentRubyLines() {
        String source = "Ru(ル)\r\n漢A(かな)";
        var runs = List.of(
                new RoleRun(1, 0, 2), new RoleRun(2, 2, 3),
                new RoleRun(4, 3, 4), new RoleRun(2, 4, 5),
                new RoleRun(1, 5, 8), new RoleRun(1, 8, 9),
                new RoleRun(2, 9, 10), new RoleRun(5, 10, 12), new RoleRun(2, 12, 13));
        Group first = findGroup(source, runs, 0);
        assertEquals(new Group(0, 2, 3, 4, 5, false, 4), first);
        Group second = findGroup(source, runs, first.next());
        assertEquals(new Group(7, 9, 10, 12, 13, true, 9), second);
        assertEquals("\r\n", source.substring(first.end(), second.start()));
    }

    @Test
    public void legacyOutlineGetsWordBoundariesOnlyInsideACompleteRubyChild() {
        String text = "Ruby(note)";
        Group group = findGroup(text, List.of(new RoleRun(1, 0, 4),
                new RoleRun(2, 4, 5), new RoleRun(4, 5, 9), new RoleRun(2, 9, 10)), 0);
        var breaks = java.text.BreakIterator.getLineInstance(java.util.Locale.ROOT);
        assertTrue(NativeCaptionRuby.containsRubyText(group, 0, 4));
        assertTrue(NativeCaptionRuby.containsRubyText(group, 5, 9));
        assertFalse(NativeCaptionRuby.containsRubyText(group, 0, 9));
        assertFalse(NativeCaptionRuby.containsRubyText(group, 4, 5));
        assertFalse(NativeCaptionFormatting.isWholeLegacyOutlineWord(text, 0, 4, breaks));
        assertTrue(NativeCaptionFormatting.isWholeLegacyOutlineWord(text.substring(0, 4), 0, 4, breaks));
        assertFalse(NativeCaptionFormatting.isWholeLegacyOutlineWord("note", 0, 2, breaks));
    }

    @Test
    public void uniformRubyBackgroundMayExtendIntoAdjacentText() {
        assertEquals(12, NativeCaptionRuby.extendBackgroundCoverage(5, 5, 12, 0, 20));
        assertEquals(8, NativeCaptionRuby.extendBackgroundCoverage(5, 5, 12, 0, 8));
        assertEquals(12, NativeCaptionRuby.extendBackgroundCoverage(8, 5, 12, 8, 20));
        assertEquals(-1, NativeCaptionRuby.extendBackgroundCoverage(8, 5, 12, 7, 20));
        assertEquals(-1, NativeCaptionRuby.extendBackgroundCoverage(8, 5, 12, 9, 20));
        assertEquals(-1, NativeCaptionRuby.extendBackgroundCoverage(12, 5, 12, 12, 20));
    }
}
