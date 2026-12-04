/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patches.youtube.layout.miniplayer.miniplayerPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.*

class CaptionDefaultSelectionPatchTest {
    @Test
    fun `both gates preserve callback parameters native consumers and Miniplayer policy`(@TempDir temp: File) {
        verify(temp, true)
    }

    @Test
    fun `captions work without the Miniplayer patch`(@TempDir temp: File) {
        verify(temp, false)
    }

    private fun verify(temp: File, withMiniplayer: Boolean) {
        val apk = System.getProperty("captionsApk")
        assumeTrue(!apk.isNullOrBlank())
        lateinit var manager: MutableClass
        var originalRegisters = 0
        var originalSessionPolicies = 0
        val fixture = patch {
            dependsOn(captionsPatch)
            if (withMiniplayer) dependsOn(miniplayerPatch)
            execute {
                manager = DefaultCaptionTrackFingerprint.classDef
                val original = SubtitleManagerDefaultTrackGateFingerprint.method.implementation!!
                originalRegisters = original.registerCount
                originalSessionPolicies = original.instructions.count {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "restoreCaptionPreference"
                }
            }
        }
        Patcher(PatcherConfig(File(apk), temp, verifier = SdkDexVerifier(File(requireNotNull(System.getenv("ANDROID_HOME")))), validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking { patcher().collect { assertNull(it.exception, it.exception?.stackTraceToString()) } }
            fun reference(instruction: Any) = ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.name
            val callback = manager.methods.single { m -> m.implementation?.instructions?.any { reference(it) == "enableRememberedCaptions" } == true }
            val code = callback.implementation!!.instructions.toList()
            val sites = code.indices.filter { reference(code[it]) == "enableRememberedCaptions" }
            assertEquals(2, sites.size)
            assertTrue(callback.p0Register >= originalRegisters, "Original pX storage must be outside native reused slots")
            val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
            val sessionPolicy = code.indices.filter { reference(code[it]) == "restoreCaptionPreference" }
            assertEquals(originalSessionPolicies, sessionPolicy.size, "Existing session hooks must be preserved")
            for (call in sites) {
                assertEquals(Opcode.IGET_OBJECT, code[call - 5].opcode)
                assertEquals(callback.p0Register, (code[call - 6] as TwoRegisterInstruction).registerB)
                assertEquals(callback.p0Register + 1, (code[call - 3] as TwoRegisterInstruction).registerB)
                assertEquals(Opcode.IF_EQZ, code[call - 4].opcode, "Cleared playback must bypass the override")
                assertEquals(Opcode.IF_NE, code[call - 2].opcode, "Replaced playback must bypass the override")
                for (guard in listOf(call - 4, call - 2)) {
                    assertEquals(addresses[call + 2], addresses[guard] + (code[guard] as OffsetInstruction).codeOffset)
                }
                assertEquals(Opcode.IF_EQZ, code[call + 3].opcode)
                assertEquals((code[call + 1] as OneRegisterInstruction).registerA, (code[call + 3] as OneRegisterInstruction).registerA)
                assertEquals(Opcode.NEW_INSTANCE, code[call + 4].opcode)
                assertNotNull(reference(code[call + 5]), "Native ordinary/segmented getter must remain in place")
                if (sessionPolicy.isNotEmpty()) {
                    assertEquals("restoreCaptionPreference", reference(code[call - 8]), "Resolved saved-session policy must execute immediately before our guard")
                }
                assertFalse(code.take(call - 6).withIndex().any { (index, instruction) ->
                    instruction is OffsetInstruction && addresses[index] + instruction.codeOffset == addresses[call + 3]
                }, "Incoming native branches must not bypass the guard")
            }
            assertTrue(manager.fields.none { "captionDefaultOwner" in it.name })
            patcher.get()
            println("Both local-playback gates and unchanged native consumers passed SDK/cross-DEX verification")
        }
    }
}
