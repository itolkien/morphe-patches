/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.patches.youtube.layout.captions;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;

import javax.tools.ToolProvider;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the real visibility policy with isolated preference/player boundaries, without Android startup. */
public class CaptionVisibilityTransitionTest {
    private static Path workspace;
    private static URLClassLoader loader;
    private static Class<?> policy, settings, video, memory;

    @BeforeAll public static void loadPolicy() throws Exception {
        workspace = Files.createTempDirectory("caption-visibility-test");
        Map<String, String> stubs = Map.of(
                "app.morphe.extension.shared.settings.EnumSetting", """
                    public class EnumSetting {
                        private Enum value;
                        public Enum get() { return value; }
                        public void save(Object value) { this.value = (Enum) value; }
                    }
                    """,
                "app.morphe.extension.youtube.settings.Settings", """
                    import app.morphe.extension.shared.settings.EnumSetting;
                    public class Settings {
                        public static final EnumSetting VIDEO_CAPTION_VISIBILITY = new EnumSetting();
                        public static final EnumSetting SHORTS_CAPTION_VISIBILITY = new EnumSetting();
                        public static final EnumSetting SHORTS_AUTO_CAPTIONS_STYLE = new EnumSetting();
                        public static final EnumSetting AUTO_CAPTIONS_STYLE = new EnumSetting();
                    }
                    """,
                "app.morphe.extension.youtube.patches.VideoInformation", """
                    public class VideoInformation {
                        public static boolean shorts;
                        public static String id = "watch000001";
                        public static Object epoch = new Object();
                        public static String getStartingOrPlayingVideoId() { return id; }
                        public static Object captionPlaybackEpoch() { return epoch; }
                        public static boolean isVideoId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{11}"); }
                        public static boolean isShortsPlayerInFront() { return shorts; }
                    }
                    """,
                "app.morphe.extension.youtube.shared.PlayerType", """
                    public enum PlayerType {
                        NONE, WATCH_WHILE_PICTURE_IN_PICTURE;
                        public static PlayerType getCurrent() { return NONE; }
                    }
                    """,
                "app.morphe.extension.shared.Logger", """
                    public class Logger {
                        public interface LogMessage { String get(); }
                        public static void printException(LogMessage message, Exception ex) {}
                    }
                    """,
                "app.morphe.extension.youtube.patches.captions.CaptionPlaybackTrace", """
                    public class CaptionPlaybackTrace {
                        public static boolean enabled() { return false; }
                    }
                    """
        );
        var arguments = new ArrayList<String>();
        arguments.add("-d");
        arguments.add(workspace.toString());
        for (var entry : stubs.entrySet()) {
            String name = entry.getKey();
            Path source = workspace.resolve(name.replace('.', '/') + ".java");
            Files.createDirectories(source.getParent());
            Files.writeString(source, "package " + name.substring(0, name.lastIndexOf('.')) + ";\n" + entry.getValue());
            arguments.add(source.toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));
        String policyName = "app.morphe.extension.youtube.patches.captions.AutoCaptionsPatch";
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("extensions/youtube"))) root = root.getParent();
        URL runtime = root.resolve("extensions/youtube/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes").toUri().toURL();
        loader = new URLClassLoader(new URL[]{workspace.toUri().toURL(), runtime},
                CaptionVisibilityTransitionTest.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    if (stubs.containsKey(name) || name.equals(policyName) || name.startsWith(policyName + "$")
                            || name.startsWith("app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch")) {
                        Class<?> type = findLoadedClass(name);
                        if (type == null) type = findClass(name);
                        if (resolve) resolveClass(type);
                        return type;
                    }
                    return super.loadClass(name, resolve);
                }
            }
        };
        policy = loader.loadClass(policyName);
        memory = loader.loadClass(policyName + "$ManualVisibility");
        settings = loader.loadClass("app.morphe.extension.youtube.settings.Settings");
        video = loader.loadClass("app.morphe.extension.youtube.patches.VideoInformation");

    }

    @AfterAll public static void closePolicy() throws Exception {
        if (loader != null) loader.close();
        if (workspace != null) try (var files = Files.walk(workspace)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    @BeforeEach public void resetMemory() throws Exception {
        save("VIDEO_CAPTION_VISIBILITY", choice("UNSET"));
        save("SHORTS_CAPTION_VISIBILITY", choice("UNSET"));
        video.getField("id").set(null, "watch000001");
        video.getField("epoch").set(null, new Object());
        video.getField("shorts").setBoolean(null, false);
    }

    @Test public void shortsOffDoesNotOverwriteWatchOn() throws Exception {
        remember(false, true);
        remember(true, false);
        assertEquals(choice("ON"), remembered(false));
        assertEquals(choice("OFF"), remembered(true));
        assertAutomaticPolicy(false, false);
        assertAutomaticPolicy(true, true);
    }

    @Test public void watchOffDoesNotOverwriteShortsOn() throws Exception {
        remember(true, true);
        remember(false, false);
        assertEquals(choice("ON"), remembered(true));
        assertEquals(choice("OFF"), remembered(false));
        assertAutomaticPolicy(true, false);
        assertAutomaticPolicy(false, true);
    }

    @Test public void tracksLoadedCanRestoreWatchOnWithNoNativeSelection() throws Exception {
        tracksLoadedRestoresOn(false);
    }

    @Test public void tracksLoadedCanRestoreShortsOnWithNoNativeSelection() throws Exception {
        tracksLoadedRestoresOn(true);
    }

    @Test public void nativeClearBypassesWatchOnRestoration() throws Exception {
        nativeClearDoesNotRestore(false);
    }

    @Test public void nativeClearBypassesShortsOnRestoration() throws Exception {
        nativeClearDoesNotRestore(true);
    }

    @Test public void watchOffDoesNotRestoreAnAbsentTrack() throws Exception {
        tracksLoadedKeepsOff(false);
    }

    @Test public void shortsOffDoesNotRestoreAnAbsentTrack() throws Exception {
        tracksLoadedKeepsOff(true);
    }

    @Test public void repairedGateRestoresWatchOnAfterShortsOff() throws Exception {
        remember(false, true);
        remember(true, false);
        video.getField("shorts").setBoolean(null, false);
        assertTrue((boolean) method("enableRememberedCaptions", boolean.class).invoke(null, false));
        assertEquals(choice("OFF"), remembered(true));
    }

    @Test public void repairedGateRestoresShortsOnAfterWatchOff() throws Exception {
        remember(true, true);
        remember(false, false);
        video.getField("shorts").setBoolean(null, true);
        assertTrue((boolean) method("enableRememberedCaptions", boolean.class).invoke(null, false));
        assertEquals(choice("OFF"), remembered(false));
    }

    @Test public void offUnsetAndAutomaticModesRetainTheNativeGate() throws Exception {
        Class<?> modes = loader.loadClass(policy.getName() + "$AutoCaptionsStyle");
        for (boolean shorts : new boolean[]{false, true}) {
            video.getField("shorts").setBoolean(null, shorts);
            for (String value : new String[]{"ON", "OFF", "UNSET"}) {
                save(shorts ? "SHORTS_CAPTION_VISIBILITY" : "VIDEO_CAPTION_VISIBILITY", choice(value));
                for (Object mode : modes.getEnumConstants()) {
                    save("AUTO_CAPTIONS_STYLE", mode);
                    for (boolean nativeEnabled : new boolean[]{true, false}) {
                        assertEquals(nativeEnabled || value.equals("ON"),
                            method("enableRememberedCaptions", boolean.class).invoke(null, nativeEnabled));
                    }
                }
            }
        }
    }

    private void tracksLoadedKeepsOff(boolean shorts) throws Exception {
        remember(!shorts, true);
        remember(shorts, false);
        assertFalse((boolean) method("shouldRestoreRememberedTrack", int.class).invoke(null, 2));
        assertEquals(choice("ON"), remembered(!shorts));
    }

    private static void assertAutomaticPolicy(boolean shorts, boolean disabled) throws Exception {
        video.getField("shorts").setBoolean(null, shorts);
        method("setCaptionSelectionReason", int.class).invoke(null, 2);
        Class<?> modes = loader.loadClass(policy.getName() + "$AutoCaptionsStyle");
        for (Object mode : modes.getEnumConstants()) {
            save("AUTO_CAPTIONS_STYLE", mode);
            for (boolean nativeDisabled : new boolean[]{true, false}) {
                assertEquals(disabled, method("disableAutoCaptions", boolean.class).invoke(null, nativeDisabled));
            }
        }
    }

    private void tracksLoadedRestoresOn(boolean shorts) throws Exception {
        remember(!shorts, false);
        remember(shorts, true);
        assertTrue((boolean) method("shouldRestoreRememberedTrack", int.class).invoke(null, 2));
        assertEquals(choice("OFF"), remembered(!shorts));
    }

    private void nativeClearDoesNotRestore(boolean shorts) throws Exception {
        remember(!shorts, false);
        remember(shorts, true);
        // Teardown clears stay empty; only the separate readiness hook may restore ON.
        assertEquals(choice("ON"), remembered(shorts));
        assertFalse((boolean) method("shouldRestoreRememberedTrack", int.class).invoke(null, 0));
        assertEquals(choice("ON"), remembered(shorts));
        assertEquals(choice("OFF"), remembered(!shorts));
    }

    private static void remember(boolean shorts, boolean enabled) throws Exception {
        video.getField("shorts").setBoolean(null, shorts);
        method("rememberManualChoice", boolean.class, String.class).invoke(null, enabled, "test");
    }

    private static Object remembered(boolean shorts) throws Exception {
        return method("rememberedVisibility", boolean.class).invoke(null, shorts);
    }

    private static Object choice(String name) throws Exception {
        return memory.getField(name).get(null);
    }

    private static void save(String name, Object value) throws Exception {
        Object setting = settings.getField(name).get(null);
        setting.getClass().getMethod("save", Object.class).invoke(setting, value);
    }

    private static Method method(String name, Class<?>... parameters) throws Exception {
        Method result = policy.getDeclaredMethod(name, parameters);
        result.setAccessible(true);
        return result;
    }
}
