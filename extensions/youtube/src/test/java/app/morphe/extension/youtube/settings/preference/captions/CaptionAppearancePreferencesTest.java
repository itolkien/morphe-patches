/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.FONT;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.TEXT_OPACITY;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.WINDOW_COLOR;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.WINDOW_OPACITY;
import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle;
import app.morphe.extension.youtube.patches.captions.CaptionSettingsMigration;

public class CaptionAppearancePreferencesTest {
    private static String migrateGeometry(String settings) {
        return CaptionSettingsMigration.prepareBackup(settings, "", "");
    }

    @Test
    public void malformedSettingsReachTheSharedImporterUnchanged() {
        String malformed = "{\"caption_width_native_percent\":";
        assertEquals(malformed, migrateGeometry(malformed));
    }

    @Test
    public void explicitBilingualValuesAndModernDefaultsArePreserved() throws Exception {
        JSONObject migrated = new JSONObject(migrateGeometry("""
                {"caption_width":80, "bilingual_caption_width":100}
                """));
        assertEquals(100, migrated.getInt("bilingual_caption_width"));
        String currentExport = "\"caption_scale\": 120";
        assertEquals(currentExport, migrateGeometry(currentExport));
    }

    @Test
    public void olderBackupsPreserveStylesAndFullResetRemainsExplicit() throws Exception {
        String single = "1,-1,-1,0,-1,-1,-1,-1,-1,-1";
        String dual = "1,1,-1,-1,-1,-1,-1,-1,-1,-1";
        String old = CaptionSettingsMigration.prepareBackup(
                "\"caption_scale\": 120,", single, dual);
        assertEquals(single, new JSONObject(old).getString("caption_style_profile"));
        assertEquals(dual, new JSONObject(old).getString("bilingual_caption_style_profile"));
        assertEquals(old, CaptionSettingsMigration.prepareBackup(old, single, dual));
        assertEquals("{}", CaptionSettingsMigration.prepareBackup("{}", single, dual));
        String explicit = "\"caption_style_profile\":\"\",";
        assertEquals(explicit, CaptionSettingsMigration.prepareBackup(explicit, single, dual));
    }
    @Test
    public void oldLanguageSlotsConvertOnceAndExplicitEmptyListsWin() throws Exception {
        String old = "{\"preferred_caption_language\":\"pt-BR\",\"caption_fallback_language_1\":\"ja\","
                + "\"caption_favorite_language_2\":\"de\",\"caption_favorite_language_3\":\"ja\"}";
        String modern = CaptionSettingsMigration.prepareBackup(old, "", "");
        var values = new JSONObject(modern);
        assertEquals("pt-br,ja", values.getString("caption_language_order"));
        assertEquals("de,ja", values.getString("caption_favorites"));
        assertEquals(modern, CaptionSettingsMigration.prepareBackup(modern, "", ""));
        values.put("caption_language_order", "").put("caption_favorites", "");
        assertEquals(values.toString(), CaptionSettingsMigration.prepareBackup(values.toString(), "", ""));
    }

    @Test
    public void primaryResetPreservesInheritedSecondaryAndSharedWindow() {
        var prior = CaptionAppearanceStyle.DEFAULT.with(FONT, 1).with(TEXT_OPACITY, 0)
                .with(WINDOW_COLOR, 3).with(WINDOW_OPACITY, 0);
        var reset = CaptionAppearanceEditor.resetPrimaryStyle(prior, "", 135, -1, 100);

        assertEquals(CaptionAppearanceStyle.DEFAULT.with(WINDOW_COLOR, 3).with(WINDOW_OPACITY, 0),
                CaptionAppearanceStyle.decode(reset.primaryStyle()));
        assertEquals(CaptionAppearanceStyle.DEFAULT.with(FONT, 1).with(TEXT_OPACITY, 0),
                CaptionAppearanceStyle.decode(reset.secondaryStyle()));
        assertEquals(135, reset.secondarySize());
    }

    @Test
    public void importedFontsAreIndependentAndDeletingOnePreservesOtherFields() {
        var single = CaptionFontPicker.withCustomFont("", "", false, 1024);
        var primary = CaptionFontPicker.withCustomFont(
                CaptionAppearanceStyle.DEFAULT.with(TEXT_OPACITY, 3).encode(), "", false, 2048);
        var secondary = CaptionFontPicker.withCustomFont("", primary, true, 3072);
        assertEquals(1024, CaptionAppearanceStyle.decode(single).get(FONT));
        assertEquals(2048, CaptionAppearanceStyle.decode(primary).get(FONT));
        assertEquals(3072, CaptionAppearanceStyle.decode(secondary).get(FONT));
        assertEquals(3, CaptionAppearanceStyle.decode(secondary).get(TEXT_OPACITY));
        assertEquals("", CaptionAppearanceEditor.withoutFont(single, 1024, false));
        assertEquals(primary, CaptionAppearanceEditor.withoutFont(primary, 1024, false));
        assertEquals(secondary, CaptionAppearanceEditor.withoutFont(secondary, 1024, true));
        var reset = CaptionAppearanceStyle.decode(CaptionAppearanceEditor.withoutFont(secondary, 3072, true));
        assertEquals(-1, reset.get(FONT));
        assertEquals(3, reset.get(TEXT_OPACITY));
    }
}
