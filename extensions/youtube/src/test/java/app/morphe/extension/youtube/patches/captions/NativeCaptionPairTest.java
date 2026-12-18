/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.FakeTranslator.session;
import static org.junit.Assert.*;

import org.junit.Test;

import java.util.List;
import java.util.Objects;

import app.morphe.extension.youtube.patches.captions.CaptionFixtures.Cue;
import app.morphe.extension.youtube.patches.captions.CaptionFixtures.Timeline;

public class NativeCaptionPairTest {
    private static final List<Long> EVENTS = List.of(0L, 1000L, 2000L);

    private Timeline track(List<?> early, List<?> late) {
        return new Timeline(EVENTS, time -> time < 1000 ? early : late);
    }

    @Test
    public void invalidatedTranslationKeepsTheCurrentlyInstalledNativeCaption() {
        var primary = new Cue(4, new StringBuilder("Native styled primary"), null);
        var state = new StableCaptionBlocks.State(false);

        var result = StableCaptionBlocks.present(installedTimeline(state, List.of(primary)), 100);
        assertEquals(1, result.size());
        assertSame(primary, result.get(0));
    }

    private Timeline installedTimeline(StableCaptionBlocks.State state, List<?> captions) {
        return new Timeline(EVENTS, time -> captions, state);
    }

    @Test public void preservesAllEffectLayersAndAssignsStableDistinctIds() {
        CharSequence style = new StringBuilder("styled");
        var first = track(List.of(new Cue(0,style,null),new Cue(1,style,null)),List.of(new Cue(1,style,null)));
        var second = track(List.of(new Cue(0,"second",null)),List.of(new Cue(0,"later",null)));
        var pair = new NativeCaptionPair(new UploadedCaptionPair(first,second),null);
        var state = new StableCaptionBlocks.State(false); state.nativePair = pair;
        var early = pair.at(0, state, state.nativeRequest, null); var late = pair.at(1500, state, state.nativeRequest, null);
        assertEquals(3,early.size());
        Cue a=(Cue)early.get(0), b=(Cue)early.get(1), c=(Cue)early.get(2);
        assertSame(style,a.text()); assertSame(style,b.text());
        assertNotEquals(a.id(),b.id()); assertNotEquals(a.id(),c.id()); assertNotEquals(b.id(),c.id());
        assertEquals(b.id(),((Cue)late.get(0)).id()); assertEquals(c.id(),((Cue)late.get(1)).id());
        assertFalse(a.frame().usesBlockLayout()); assertFalse(b.frame().usesBlockLayout());
        assertFalse(a.frame().secondaryNativeCaption()); assertTrue(c.frame().secondaryNativeCaption());
        assertEquals(0,((Cue)first.patch_getOriginalCaptions(0).get(0)).id());
        assertNull(((Cue)first.patch_getOriginalCaptions(0).get(0)).frame());
    }

    private CaptionSession fallback(boolean primary, boolean secondary) {
        return session(List.of(new StableCaptionBlockPolicy.Block(0,2000,"source",true)),
                "en","tr","de",(from,to,texts)->texts.stream().map(text->to+":"+text).toList(),
                Runnable::run,ignoredSession->{},ignoredSession->{},primary,secondary);
    }

    @Test public void missingPrimaryUsesPrimaryFallbackAndPreservesNativeSecondary() {
        var second=track(List.of(new Cue(0,"native second",null)),List.of());
        var source=track(List.of(new Cue(0,"source",null)),List.of());
        var pair=new NativeCaptionPair(new UploadedCaptionPair(null,second),source);
        var state=new StableCaptionBlocks.State(false);state.nativePair=pair;var session=fallback(true,false);
        var cues=pair.at(100, state, state.nativeRequest, session);assertEquals(2,cues.size());
        Cue nativeCue=(Cue)cues.get(0),translated=(Cue)cues.get(1);
        assertTrue(nativeCue.frame().secondaryNativeCaption());assertFalse(translated.frame().secondaryNativeCaption());
        assertFalse(translated.frame().nativeStyle);assertNotEquals(nativeCue.id(),translated.id());
        session.demand(100, 1);var text=pair.fallback(Objects.requireNonNull(session.snapshot(100, true)));
        assertEquals("tr:source",text.primary());assertEquals("",text.secondary());
    }

    @Test public void extremeIdsRemainDistinctThroughSeekAndExhaustionRestoresTheWholePrimary() {
        var ids = List.of(0, 1, -1, -2, Integer.MIN_VALUE, Integer.MAX_VALUE, (1 << 30) - 1);
        var cues = new java.util.ArrayList<Cue>();
        for (int id : ids) cues.add(new Cue(id, "native", null));
        var track = track(cues, List.of());
        var pair = new NativeCaptionPair(new UploadedCaptionPair(track, track), null);
        var state = new StableCaptionBlocks.State(false);
        var primary = List.of(new Cue(42, "original", null));
        state.unmergedPrimary = track(primary, List.of());
        state.nativePair = pair;
        var seen = new java.util.HashSet<Integer>();
        var initial = pair.at(0, state, null, null);
        for (Object item : initial) {
            int id = ((Cue) item).id();
            assertTrue(id >= 0);
            assertTrue(seen.add(id));
        }
        assertEquals(2 * ids.size(), seen.size());
        assertTrue(pair.at(1200, state, null, null).isEmpty());
        assertEquals(initial, pair.at(0, state, null, null));
        for (int i = 3; i <= 20_010; i++) cues.add(new Cue(-i, "many", null));
        assertSame(primary, pair.at(0, state, null, null));
        cues.subList(ids.size(), cues.size()).clear();
        assertEquals(initial, pair.at(0, state, null, null));
    }
}
