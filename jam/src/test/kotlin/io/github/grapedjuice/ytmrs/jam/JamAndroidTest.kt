package io.github.grapedjuice.ytmrs.jam

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the JVM these tests run on has and an older Android does not, looked for in the compiled classes. */
class JamAndroidTest {
    /**
     * `URLEncoder.encode` and `URLDecoder.decode` with a Charset came with Android 13. On an older
     * phone the call throws an Error on the connection's coroutine, which closes the app.
     */
    @Test
    fun urlsAreEncodedWithoutTheAndroid13Calls() {
        val classes = File(JamConnection::class.java.protectionDomain.codeSource.location.toURI())
            .walk().filter { it.extension == "class" }.toList()
        assertTrue(classes.any { it.name == "JamConnection.class" }, "no compiled classes to look in")
        val found = classes.filter { file ->
            // Names and signatures are plain text in a class file.
            val text = file.readText(Charsets.ISO_8859_1)
            ("java/net/URLEncoder" in text || "java/net/URLDecoder" in text) &&
                "(Ljava/lang/String;Ljava/nio/charset/Charset;)Ljava/lang/String;" in text
        }
        assertEquals(emptyList(), found.map { it.name })
    }
}
