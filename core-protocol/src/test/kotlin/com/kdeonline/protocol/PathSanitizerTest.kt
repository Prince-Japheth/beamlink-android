package com.kdeonline.protocol

import com.kdeonline.protocol.util.PathSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PathSanitizerTest {
    @Test
    fun traversalAndSpecialCharsAreStripped() {
        assertEquals("passwd", PathSanitizer.sanitizeFileName("../../etc/passwd"))
        assertEquals("secret.txt", PathSanitizer.sanitizeFileName("..\\..\\secret.txt"))
        assertEquals("shared_file", PathSanitizer.sanitizeFileName("..."))
        assertEquals("ab_c_d_e.png", PathSanitizer.sanitizeFileName("a\u0000b:c*d?e.png"))
    }

    @Test
    fun longNamesKeepExtension() {
        val raw = "a".repeat(200) + ".mp4"
        val clean = PathSanitizer.sanitizeFileName(raw)
        assertTrue(clean.length <= PathSanitizer.MAX_FILE_NAME_LENGTH)
        assertTrue(clean.endsWith(".mp4"))
    }
}

