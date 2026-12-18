/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;
import static org.junit.Assert.*;

import org.junit.Test;

import java.util.List;

public class NativeCaptionPlacementTest {
    private static NativeCaptionPlacement.Placement fit(List<NativeCaptionPlacement.Bounds> primary,
            List<NativeCaptionPlacement.Bounds> companion, int top, int bottom, int gap) {
        return NativeCaptionPlacement.fitLanguages(primary, companion, top, bottom, gap, false, false, false);
    }

    @Test
    public void onlyGeneratedUnstyledFramesCanUseDefaultBlockPlacement() {
        var publisher = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(false), 0, 0);
        var nativeStyled = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(true), 0, 0, 0, true);
        assertFalse(publisher.usesDefaultBlockPlacement());
        assertFalse(nativeStyled.usesDefaultBlockPlacement());
    }

    private NativeCaptionPlacement.Bounds b(int x,int y,int w,int h) {return new NativeCaptionPlacement.Bounds(x,y,x+w,y+h);}

    @Test public void lateCompanionKeepsUpperRowStationaryWithinSafeBounds() {
        // The native window grows upwards from 950. Reserve one matching row plus a 12 px gap.
        int pending = 820 + NativeCaptionPlacement.fitReservation(0, b(0, 820, 500, 130), 0, 1080, -142);
        assertEquals(678, pending);
        assertEquals(pending, 734 + NativeCaptionPlacement.fitReservation(0, b(0, 734, 500, 216), 0, 1080, -56));
        assertEquals(pending, 622 + NativeCaptionPlacement.fitReservation(0, b(0, 622, 500, 328), 0, 1080, 56));
        assertEquals(12, NativeCaptionPlacement.fitReservation(0, b(0, 622, 500, 328), 0, 962, 56));
        assertEquals(-8, NativeCaptionPlacement.fitReservation(-8, b(0, 622, 500, 328), 0, 942, 56));
    }

    @Test public void transitiveEffectLayersStayTogether() {
        var p=fit(List.of(b(0,80,20,20)),List.of(b(0,80,20,20),b(0,70,20,20),b(0,60,20,20)),0,120,2);
        assertEquals(-22,p.primaryOffsets()[0]);assertArrayEquals(new int[]{20,20,20},p.offsets());
    }

    @Test public void impossiblePairWithholdsCompanionInBothOrders() {
        var each = List.of(b(0, 0, 40, 30));
        for (boolean below : new boolean[]{true, false})
            assertNull(NativeCaptionPlacement.fitLanguages(each, each, 0, 32, 3, below, false, false));
        assertNotNull(fit(each, each, 0, 63, 3));
    }

    @Test public void measuredDialogueAgreesWithExhaustiveIntegerPlacement() {
        // Independent oracle for holes, reversed order, protected anchors and oversized cues.
        java.util.Random random = new java.util.Random(60517);
        for (int i = 0; i < 5000; i++) {
            int height = 1 + random.nextInt(20), gap = random.nextInt(4);
            var a = b(0, random.nextInt(height), 8, 1 + random.nextInt(height));
            var b = b(random.nextBoolean() ? 0 : 10, random.nextInt(height), 8, 1 + random.nextInt(height));
            boolean below = random.nextBoolean(), fixedA = random.nextBoolean(), fixedB = random.nextBoolean();
            boolean exists = false;
            for (int y = fixedA ? a.top() : 0; y <= (fixedA ? a.top() : height - (a.bottom() - a.top())); y++) {
                for (int z = fixedB ? b.top() : 0; z <= (fixedB ? b.top() : height - (b.bottom() - b.top())); z++) {
                    int bottomA = y + a.bottom() - a.top(), bottomB = z + b.bottom() - b.top();
                    if (bottomB > height) continue;
                    boolean eitherOrder = fixedA || fixedB;
                    int space = fixedA && fixedB ? 0 : gap;
                    exists |= a.right() <= b.left() || ((!below || eitherOrder) && bottomA + space <= z)
                            || ((below || eitherOrder) && bottomB + space <= y);
                }
            }
            var result = NativeCaptionPlacement.fitLanguages(List.of(a), List.of(b), 0, height, gap, below, fixedA, fixedB);
            assertEquals("trial " + i, exists, result != null);
            if (result != null) {
                int dy = result.primaryOffsets()[0], dz = result.offsets()[0];
                if (fixedA) assertEquals(0, dy);
                else assertTrue(a.top() + dy >= 0 && a.bottom() + dy <= height);
                if (fixedB) assertEquals(0, dz);
                else assertTrue(b.top() + dz >= 0 && b.bottom() + dz <= height);
                assertTrue(a.right() <= b.left() || a.bottom() + dy <= b.top() + dz || b.bottom() + dz <= a.top() + dy);
            }
        }
    }
}
