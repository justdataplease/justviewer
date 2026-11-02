package com.justdataplease.justviewer.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedLinksTest {
    private val id = "1AbCdEfGhIjKlMnOpQrStUvWxYz012345"

    @Test
    fun readsDriveFolderLinks() {
        assertEquals(id, DriveLinks.folderId("https://drive.google.com/drive/folders/$id?usp=sharing"))
        assertEquals(id, DriveLinks.folderId("  https://drive.google.com/drive/u/1/folders/$id  "))
        assertEquals(id, DriveLinks.folderId("https://drive.google.com/open?id=$id&authuser=0"))
        assertEquals(id, DriveLinks.folderId("drive.google.com/drive/mobile/folders/$id"))
    }

    @Test
    fun leavesOtherTextAlone() {
        assertNull(DriveLinks.folderId("gs://cloud-samples-data/vision/"))
        assertNull(DriveLinks.folderId("https://example.com/folders/$id"))
        assertNull(DriveLinks.folderId(id))
    }

    @Test
    fun knowsADesktopClientId() {
        assertTrue(OwnClientAuth.looksLikeClientId("123456789012-abcdefghij0123456789klmnopqrstuv.apps.googleusercontent.com"))
        assertTrue(OwnClientAuth.looksLikeClientId(" 42-x1.apps.googleusercontent.com "))
        assertFalse(OwnClientAuth.looksLikeClientId("GOCSPX-secretlookingvalue"))
        assertFalse(OwnClientAuth.looksLikeClientId("my-project-id"))
    }
}
