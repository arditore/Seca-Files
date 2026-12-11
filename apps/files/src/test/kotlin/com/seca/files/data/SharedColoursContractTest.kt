package com.seca.files.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The names Seca Contacts' provider answers to, as `SharedProfilesContract` in the Seca repository
 * (core/contacts) spells them. A palette picked in one Seca app is the palette of all only while
 * these match, so a change on either side has to fail here first.
 */
class SharedColoursContractTest {

    @Test
    fun `the provider and its permission`() {
        assertEquals("com.seca.contacts.profiles", SharedColours.AUTHORITY)
        assertEquals("com.seca.permission.READ_PROFILES", SharedColours.PERMISSION)
    }

    @Test
    fun `the columns of the settings row`() {
        assertEquals("palette", SharedColours.COLUMN_PALETTE)
        assertEquals("black", SharedColours.COLUMN_BLACK)
    }
}
