package com.cse489.smartlandmarks

import org.junit.Assert.*
import org.junit.Test

class ImageUrlSecurityTest {
    @Test fun documentedRelativeImagePathAllowed() {
        assertEquals(LandmarkApi.BASE + "uploads/example.jpg", LandmarkApi.imageUrl("uploads/example.jpg")?.toString())
    }
    @Test fun untrustedImageUrlsRejected() {
        listOf("https://example.com/uploads/a.jpg", "http://labs.anontech.info/cse489/exm3/uploads/a.jpg",
            "https://labs.anontech.info:444/cse489/exm3/uploads/a.jpg", "../uploads/a.jpg", "uploads/../api.php",
            "uploads/a.jpg?key=example", "https://name@labs.anontech.info/cse489/exm3/uploads/a.jpg").forEach {
            assertNull(it, LandmarkApi.imageUrl(it))
        }
    }
}
