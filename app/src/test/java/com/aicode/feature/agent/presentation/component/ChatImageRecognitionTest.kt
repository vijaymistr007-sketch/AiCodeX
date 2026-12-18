package com.aicode.feature.agent.presentation.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImageRecognitionTest {
    @Test fun supportedMimeTypesWorkWithoutAnExtension() {
        for (mime in listOf("image/jpeg", "IMAGE/PNG", "image/gif", "image/webp")) {
            assertTrue(mime, isChatImage("photo", mime))
        }
    }

    @Test fun supportedExtensionsWorkWithGenericMimeType() {
        for (extension in listOf("jpg", "JPEG", "png", "gif", "WebP")) {
            assertTrue(extension, isChatImage("photo.$extension", "application/octet-stream"))
        }
    }

    @Test fun unsupportedFormatsAndMisleadingNamesAreRejected() {
        assertFalse(isChatImage("icon.svg", "image/svg+xml"))
        assertFalse(isChatImage("photo.png.txt", "text/plain"))
        assertFalse(isChatImage("png", ""))
    }
}
