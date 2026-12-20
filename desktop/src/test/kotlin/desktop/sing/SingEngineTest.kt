package desktop.sing

import ai.onnxruntime.OrtEnvironment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** ONNX Runtime as the desktop carries it: only its Windows x64 libraries, and it starts from them (no model, no network). */
class SingEngineTest {
    private val jar: File = File(OrtEnvironment::class.java.protectionDomain.codeSource.location.toURI())

    @Test fun onlyTheWindowsLibrariesComeWithPrism() {
        val names = ZipFile(jar).use { z -> z.entries().asSequence().map { it.name }.toList() }
        val natives = names.filter { it.startsWith("ai/onnxruntime/native/") && !it.endsWith("/") }
        if (System.getProperty("os.name").orEmpty().startsWith("Mac")) {
            // Mac port: a Mac build carries the Apple-silicon libraries only.
            assertTrue("the Mac engine is there: $natives", "ai/onnxruntime/native/osx-aarch64/libonnxruntime.dylib" in natives)
            assertTrue("its Java bridge too", "ai/onnxruntime/native/osx-aarch64/libonnxruntime4j_jni.dylib" in natives)
            assertFalse("no Linux or Windows libraries: $natives", natives.any { "/linux-" in it || "/win-" in it || "/osx-x64" in it })
            return
        }
        assertTrue("the Windows engine is there: $natives", "ai/onnxruntime/native/win-x64/onnxruntime.dll" in natives)
        assertTrue("its Java bridge too", "ai/onnxruntime/native/win-x64/onnxruntime4j_jni.dll" in natives)
        assertFalse("no Linux or Mac libraries: $natives", natives.any { "/linux-" in it || "/osx-" in it })
        assertTrue("the Java classes are all there", names.count { it.endsWith(".class") } > 50)
        assertFalse("no signature files (it's repacked): $names", names.any { Regex("META-INF/[^/]+\\.(SF|DSA|RSA|EC)").matches(it) })
    }

    @Test fun theEngineStartsFromThem() {
        val env = OrtNetworks.environment()
        assertNotNull(env)
        assertTrue(OrtEnvironment.getAvailableProviders().isNotEmpty())
    }
}
