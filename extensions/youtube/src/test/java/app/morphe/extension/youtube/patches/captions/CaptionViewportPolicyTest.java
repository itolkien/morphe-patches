/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;

public class CaptionViewportPolicyTest {
    @Test
    public void ordinaryAppearanceUsesBlackBehindTheTextAndAClearWindow() {
        assertEquals(0xCC000000, CaptionBaseStyle.backgroundColor());
        assertEquals(0, CaptionBaseStyle.windowColor() >>> 24);
    }

    @Test
    public void ordinaryScaleFollowsTheCaptionPlaneAndPreservesCompactProportions() {
        assertEquals(13f, CaptionViewportPolicy.ordinaryFontPixels(240, 135, 13, 14), 0);
        assertEquals(13.5f, CaptionViewportPolicy.ordinaryFontPixels(384, 216, 13, 14), 0);
        assertEquals(14f, CaptionViewportPolicy.ordinaryFontPixels(252, 448, 13, 14), 0);
        assertEquals(14f, CaptionViewportPolicy.ordinaryFontPixels(400, 224, 13, 14), 0);
        float previous = 0;
        for (int height = 1; height <= 8192; height++) {
            float pixels = CaptionViewportPolicy.ordinaryFontPixels(16384, height, 13, 14);
            assertTrue(pixels >= previous && pixels <= 28);
            previous = pixels;
        }
        float tall = CaptionViewportPolicy.ordinaryFontPixels(504, 896, 13, 14);
        assertEquals(Math.sqrt(14 * 28), tall, .001);
        assertEquals(tall, CaptionViewportPolicy.ordinaryFontPixels(504, 1008, 13, 14), 0);
        assertEquals(13, CaptionViewportPolicy.ordinaryFontPixels(0, 0, 13, 14), 0);
    }

    @Test
    public void theBaseCeilingDoesNotCapAnExplicitSizeOrOverrideSavedLineOpacity() {
        float base = CaptionViewportPolicy.ordinaryFontPixels(1920, 1080, 13, 14);
        assertEquals(28, base, 0);
        assertEquals(base, CaptionViewportPolicy.scaleFontSize(base, 100), 0);
        assertEquals(42, CaptionViewportPolicy.scaleFontSize(base, 150), 0);
        assertEquals(0xB3000000, CaptionAppearanceStyle.resolveColor(CaptionBaseStyle.backgroundColor(), -1, 7));
    }

    private static final String A = "videoA00001", B = "videoB00002";

    @Test
    public void publisherWebCoordinatesAndWidthUseTheSameSafeArea() {
        int width = 1968;
        assertEquals(39, CaptionViewportPolicy.publisherWebInset(width));
        assertEquals(1889, CaptionViewportPolicy.publisherWebSafeSize(width));
        assertEquals(209, CaptionViewportPolicy.publisherWebInset(width)
                + CaptionViewportPolicy.publisherWebSafeSize(width) * 9 / 100);
        assertEquals(340, CaptionViewportPolicy.publisherWebWidth(width, 34, 9));
        assertEquals(310, CaptionViewportPolicy.publisherWebMeasureWidth(width, 34, 9, 324));
        assertEquals(585, CaptionViewportPolicy.publisherWebWidth(width, 17, 69));
        assertEquals(1303, CaptionViewportPolicy.publisherWebWidth(width, 20, 69));
        assertEquals(418, CaptionViewportPolicy.publisherCenteredWidthLimit(width, 9, 340, -1, -1));
        assertEquals(388, CaptionViewportPolicy.publisherCenteredWidthLimit(width, 9, 310, -1, -1));
        assertEquals(340, CaptionViewportPolicy.publisherCenteredWidthLimit(width, -1, 340, -1, -1));
    }

    @Test
    public void publisherBaseSizeUsesWebVideoAndPlayerBranches() {
        assertEquals(48f, CaptionViewportPolicy.publisherBaseFontPixels(1920, 1080, 2520, 1080, 1f), .001f);
        assertEquals(49.2f, CaptionViewportPolicy.publisherBaseFontPixels(1968, 1107, 1968, 2184, 1f), .001f);
        assertEquals(27.02222f, CaptionViewportPolicy.publisherBaseFontPixels(1080, 608, 1080, 608, 1f), .001f);
        assertEquals(72f, CaptionViewportPolicy.publisherBaseFontPixels(1920, 1080, 2520, 1080, 1.5f), .001f);
        assertEquals(36f, CaptionViewportPolicy.publisherBaseFontPixels(600, 1080, 1080, 1920, 1f), .001f);
        assertEquals(49.2f, CaptionViewportPolicy.publisherBaseFontPixels(1107, 1968, 1968, 2184, 1f), .001f);
    }

    @Test
    public void automaticWidthKeepsSavedManualDefaultsAndExplicitMode() {
        assertTrue(CaptionViewportPolicy.automaticWidthEnabled(-1, false, false));
        assertFalse(CaptionViewportPolicy.automaticWidthEnabled(-1, true, false));
        assertFalse(CaptionViewportPolicy.automaticWidthEnabled(-1, false, true));
        assertTrue(CaptionViewportPolicy.automaticWidthEnabled(1, true, true));
        assertFalse(CaptionViewportPolicy.automaticWidthEnabled(0, false, false));
    }

    @Test
    public void alternatePublisherAnchorUsesMeasuredWindowAndViewportWidth() {
        int left = CaptionViewportPolicy.publisherWindowLeft(960, 101, 1, 22, 72);
        int center = CaptionViewportPolicy.publisherWindowLeft(960, 101, 2, 54, 72);
        int right = CaptionViewportPolicy.publisherWindowLeft(960, 101, 4, 78, 72);
        assertEquals(251, left);
        assertEquals(462, center);
        assertEquals(607, right);
        for (int vertical : new int[]{8, 16, 32}) {
            assertEquals(left, CaptionViewportPolicy.publisherWindowLeft(960, 101, vertical | 1, 22, 72));
            assertEquals(center, CaptionViewportPolicy.publisherWindowLeft(960, 101, vertical | 2, 54, 72));
            assertEquals(right, CaptionViewportPolicy.publisherWindowLeft(960, 101, vertical | 4, 78, 72));
        }
        assertEquals(190, CaptionViewportPolicy.publisherWindowLeft(480, 101, 34, 50, 36));
        assertEquals(72, CaptionViewportPolicy.publisherWindowLeft(960, 101, 34, -1, 72));
        assertEquals(72, CaptionViewportPolicy.publisherWindowLeft(960, 101, 34, 101, 72));
        assertEquals(72, CaptionViewportPolicy.publisherWindowLeft(960, 101, 32, 50, 72));
    }

    @Test
    public void pairedWrapCanGrowIndependentlyAndReuseAlreadyOccupiedSpace() {
        // At 1920 px both the 1010 px source and 918 px translation can use one line.
        int reading = CaptionViewportPolicy.stableReadingWidth(1878, 1920, 891 + 891 / 2);
        assertEquals(1305, CaptionViewportPolicy.pairedLineLimit(891, 891, 0, reading));
        assertEquals(48, CaptionViewportPolicy.pairedLineLimit(40, 48, 0, 32));
        assertEquals(50, CaptionViewportPolicy.pairedLineLimit(40, 80, 0, 32));
        assertEquals(49, CaptionViewportPolicy.pairedLineLimit(40, 35, 33, 54));
        assertEquals(42, CaptionViewportPolicy.pairedLineLimit(40, 35, 28, 54));
        assertEquals(40, CaptionViewportPolicy.pairedLineLimit(40, 35, 12, 54));
        assertEquals(40, CaptionViewportPolicy.pairedLineLimit(40, 35, 0, 0));
    }

    @Test
    public void pairNeverWidensBeyondTheCapOrTheReadingAreaForNewSpace() {
        for (int cap = 1; cap <= 1440; cap += 13) {
            for (int own = 1; own <= cap; own += 17) {
                int area = CaptionViewportPolicy.stableReadingWidth(cap, cap + 20, own + own / 2);
                for (int peer = 1; peer <= cap; peer += 11) {
                    int limit = CaptionViewportPolicy.pairedLineLimit(own, peer, peer, area);
                    assertTrue(own <= limit && limit <= cap);
                    if (limit > Math.max(own, peer)) {
                        assertTrue(limit <= area);
                        assertTrue(limit <= peer * 1.5);
                    }
                }
            }
        }
    }

    @Test public void fullSizeCompactRowsKeepTheNativeAnchorUnlessTheyCanFit() {
        assertEquals(0, CaptionViewportPolicy.fitOffset(97, 124, 12, 128));
        assertEquals(-4, CaptionViewportPolicy.fitOffset(72, 104, 0, 100));
        assertEquals(8, CaptionViewportPolicy.fitOffset(-8, 102, 0, 130));
        assertEquals(0, CaptionViewportPolicy.fitOffset(-8, 172, 0, 130));
        assertFalse(CaptionViewportPolicy.fitsLanes(Integer.MAX_VALUE, 2, 1, Integer.MAX_VALUE));
    }

    @Test
    public void manualPositionUsesTheClippedPresenterIncludingLetterboxForBothGroupSizes() {
        var nativeSafe = CaptionViewportPolicy.verticalBounds(440, 0, 0, 20, 400);
        var fullscreen = nativeSafe.intersect(new CaptionViewportPolicy.Bounds(0, 28.5f, 800, 410.5f));
        var watch = nativeSafe.intersect(new CaptionViewportPolicy.Bounds(0, 60.5f, 800, 360.5f));
        assertEquals(new CaptionViewportPolicy.VerticalBounds(29, 410), fullscreen);
        assertEquals(new CaptionViewportPolicy.VerticalBounds(61, 360), watch);
        for (var safe : new CaptionViewportPolicy.VerticalBounds[]{fullscreen, watch}) {
            for (int height : new int[]{40, 86}) {
                assertEquals(safe.bottom() - height,
                        230 + CaptionViewportPolicy.positionOffset(0, 230, 230 + height, safe.top(), safe.bottom()), 0f);
                assertEquals((safe.top() + safe.bottom() - height) / 2f,
                        230 + CaptionViewportPolicy.positionOffset(50, 230, 230 + height, safe.top(), safe.bottom()), 0f);
                assertEquals(safe.top(),
                        230 + CaptionViewportPolicy.positionOffset(100, 230, 230 + height, safe.top(), safe.bottom()), 0f);
            }
        }
    }

    @Test
    public void basesEveryPercentageOnVisibleContentAndKeepsNativePadding() {
        assertEquals(1440, CaptionViewportPolicy.limitWindowWidth(1920, 1440, 42, 100));
        assertEquals(951, CaptionViewportPolicy.limitWindowWidth(1920, 1440, 42, 65));
        assertEquals(900, CaptionViewportPolicy.limitWindowWidth(900, 1440, 42, 100));
        assertEquals(1920, CaptionViewportPolicy.limitWindowWidth(1920, 0, 42, 100));
        assertEquals(100, CaptionViewportPolicy.limitWindowWidth(100, 10, 42, 100));
        assertEquals(100, CaptionViewportPolicy.overlayWidth(90, 100, 12));
        assertEquals(102, CaptionViewportPolicy.overlayWidth(90, 120, 12));
    }

    @Test
    public void measuredWindowFitsBothVideoEdgesAfterCentering() {
        var video = new CaptionViewportPolicy.Bounds(245.5f, 0, 1685.5f, 1080);
        int width = CaptionViewportPolicy.limitWindowWidth(1920, video.pixelWidth(), 42, 100);
        int left = CaptionViewportPolicy.centeredWindowLeft(video, 240, width);
        assertEquals(1439, width);
        assertEquals(246, left);
        assertTrue(left >= video.left());
        assertTrue(left + width <= video.right());
    }

    @Test public void automaticProviderWidthAllowsAComfortableSingleWithoutFillingThePicture() {
        // Same net picture, different effective type. On a tight screen reclaim only half the reserve.
        assertEquals(1200, CaptionViewportPolicy.providerLineLimit(1880, 800));
        assertEquals(1440, CaptionViewportPolicy.providerLineLimit(1880, 1000));
        assertEquals(435, CaptionViewportPolicy.providerLineLimit(450, 420));
        assertEquals(1, CaptionViewportPolicy.providerLineLimit(1, 1));
        for (int cap = 1; cap <= 4096; cap++) {
            for (float glyph : new float[]{6, 12, 24, 48, 96}) {
                int preferred = CaptionViewportPolicy.preferredReadingWidth(cap, glyph);
                int limit = CaptionViewportPolicy.providerLineLimit(cap, preferred);
                assertTrue(limit >= preferred && limit <= cap);
                assertTrue(limit - preferred <= preferred / 2);
            }
        }
    }

    private static CaptionViewportPolicy landscapeVideo() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        p.record(A, 1920, 1080);
        return p;
    }

    @Test
    public void malformedMetadataDoesNotOverrideValidSnapshot() {
        var p = landscapeVideo();
        p.record(A, 0, 1080);
        p.record(A, -1, 1080);
        p.record(A, 100000, 1);
        assertEquals(1229, p.height(2184, 1968, true, false));
        p.select(null);
        assertEquals(1968, p.height(2184, 1968, true, false));
    }

    @Test
    public void landscapeTransitionFitsEveryAnimatedFrameWithoutThresholdJump() {
        var p = landscapeVideo();
        // Physical Fold exit trace, in reverse for entry as well.
        int[][] frames = {
            {2184, 1968},
            {2089, 1807},
            {1974, 1613},
            {1849, 1403},
            {1810, 1336},
            {1722, 1187},
            {1599, 979},
            {1531, 864},
            {1528, 859}
        };
        for (int[] f : frames) {
            int expected = Math.min(f[1], Math.round(f[0] * 9f / 16f));
            assertEquals(
                    "animated frame " + f[0] + "x" + f[1],
                    expected,
                    p.height(f[0], f[1], true, true));
        }
        // Target orientation is landscape even if an intermediate viewport is portrait.
        assertEquals(1107, p.height(1968, 2184, true, true));
        assertEquals(2184, p.height(1968, 2184, true, false));
        assertEquals(1968, p.height(2184, 1968, false, true));
    }

    @Test
    public void asymmetricArrivalKeepsEitherHeldRowAtItsSelectedPosition() {
        for (int position : new int[]{0, 25, 50, 72, 100}) {
            float pending = CaptionViewportPolicy.positionOffset(position, 0, 156, 0, 1080);
            float complete = CaptionViewportPolicy.positionOffset(position, 0, 280, 0, 1080);
            // 140 px first row, 109 px arriving row, 15 px gap, 16 px window padding.
            for (boolean upper : new boolean[]{true, false}) {
                float before = pending + CaptionViewportPolicy.reservationOffset(position, upper, 155, 0);
                float after = complete + CaptionViewportPolicy.reservationOffset(position, upper, 31, 0);
                assertEquals(before, after + (upper ? 0 : 124), .001f);

                // A smaller secondary can leave room above its text in the native window.
                float taller = CaptionViewportPolicy.positionOffset(position, 0, 222, 0, 1080);
                float anchored = taller + 66 + CaptionViewportPolicy.reservationOffset(position, upper, 155, 66);
                assertEquals(before, anchored, .001f);
            }
        }
    }

    @Test
    public void onlyChangedInputsRequirePartMeasurement() {
        assertFalse(CaptionViewportPolicy.dualPartNeedsLayout(false, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(true, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, true, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, false, true, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, false, false, true, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, false, false, false, true));
    }

    @Test
    public void onlyChangedInputsInvalidateThePart() {
        assertFalse(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(true, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, true, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, true, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, false, true, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, false, false, true));
    }

    @Test
    public void visibilityTransitionSuppliesParentLayoutRequest() {
        assertFalse(CaptionViewportPolicy.dualOverlayNeedsForceLayout(false, true));
        assertFalse(CaptionViewportPolicy.dualOverlayNeedsForceLayout(true, false));
        assertTrue(CaptionViewportPolicy.dualOverlayNeedsForceLayout(true, true));
    }

    @Test
    public void clipsTransformedContentToTheActivePane() {
        var pane = new CaptionViewportPolicy.Bounds(100, 20, 1300, 820);
        var zoom = new CaptionViewportPolicy.Bounds(-100, -60, 1500, 900);
        assertEquals(pane, zoom.intersect(pane));
        var otherPane = new CaptionViewportPolicy.Bounds(1350, 20, 1700, 820);
        assertNull(pane.intersect(otherPane));
        assertEquals(1199, new CaptionViewportPolicy.Bounds(100.25f, 20, 1300.75f, 820).pixelWidth());
    }
}
