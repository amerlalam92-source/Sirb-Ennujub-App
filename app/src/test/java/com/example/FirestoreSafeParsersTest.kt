package com.example

import com.example.data.firestore.toObjectOrNull
import com.example.domain.hobby.HobbyBadge
import com.example.domain.progress.ProgressRequirement
import com.google.firebase.firestore.DocumentSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class FirestoreSafeParsersTest {

    @Test
    fun `toObjectOrNull returns parsed object when Firestore conversion succeeds`() {
        val doc = mock(DocumentSnapshot::class.java)
        val expected = ProgressRequirement(id = "req_1", title = "شرط 1", badgeLevel = "beginner")
        `when`(doc.id).thenReturn("req_1")
        `when`(doc.toObject(ProgressRequirement::class.java)).thenReturn(expected)

        val actual = doc.toObjectOrNull<ProgressRequirement>("TestTag")
        assertEquals(expected, actual)
    }

    @Test
    fun `toObjectOrNull returns null without throwing when Firestore conversion throws RuntimeException`() {
        val doc = mock(DocumentSnapshot::class.java)
        `when`(doc.id).thenReturn("malformed_doc_1")
        `when`(doc.toObject(ProgressRequirement::class.java))
            .thenThrow(RuntimeException("Could not deserialize object. Expected a Long, but got a String"))

        val actual = doc.toObjectOrNull<ProgressRequirement>("TestTag")
        assertNull(actual)
    }

    @Test
    fun `toObjectOrNull returns null when Firestore toObject returns null`() {
        val doc = mock(DocumentSnapshot::class.java)
        `when`(doc.id).thenReturn("missing_doc")
        `when`(doc.toObject(HobbyBadge::class.java)).thenReturn(null)

        val actual = doc.toObjectOrNull<HobbyBadge>("TestTag")
        assertNull(actual)
    }
}
