package com.cse489.smartlandmarks

import org.junit.Assert.*
import org.junit.Test

class FeatureRulesTest {
    @Test fun scoreBandsUseReturnedScores() {
        assertEquals(ScoreBand.LOW,relativeScoreBand(-8.0,-8.0,4.0))
        assertEquals(ScoreBand.MEDIUM,relativeScoreBand(-2.0,-8.0,4.0))
        assertEquals(ScoreBand.HIGH,relativeScoreBand(4.0,-8.0,4.0))
        assertEquals(ScoreBand.MEDIUM,relativeScoreBand(12.0,12.0,12.0))
        assertEquals(ScoreBand.MEDIUM,relativeScoreBand(0.0,-Double.MAX_VALUE,Double.MAX_VALUE))
    }
    @Test fun photoLimitIsEnforcedOnActualBytes() {
        val sample = byteArrayOf(1,2,3,4)
        assertArrayEquals(sample,readPhotoBytes(sample.inputStream(),4))
        assertThrows(PhotoProblem::class.java) { readPhotoBytes(sample.inputStream(),3) }
        assertThrows(PhotoProblem::class.java) { readPhotoBytes(byteArrayOf().inputStream(),4) }
    }
    @Test fun initialPostRetriesOnlyOnKnownRejectionOrNotSent() {
        assertEquals("queued",initialVisitFailureState(requestDefinitelyNotSent=true))
        assertEquals("queued",initialVisitFailureState(responseCode=403))
        assertEquals("failed",initialVisitFailureState(responseCode=400))
        assertEquals("failed",initialVisitFailureState(responseCode=404))
        assertEquals("uncertain",initialVisitFailureState())
        assertEquals("uncertain",initialVisitFailureState(responseCode=500))
    }
    @Test fun partialSnapshotKeepsValidRowsAndCountsMalformedRows() {
        val rows = collectLandmarkSnapshot(5, { it: Long -> it }) { i ->
            when (i) { 0 -> 10L; 1 -> throw InvalidLandmarkRow(); 2 -> null; 3 -> 20L; else -> throw InvalidLandmarkRow() }
        }
        assertEquals(listOf(10L,20L), rows.items)
        assertEquals(2, rows.skipped)
    }
    @Test fun emptyOrInactiveOnlySnapshotIsValid() {
        assertEquals(emptyList<Long>(),collectLandmarkSnapshot(0,{ it: Long -> it }) { null }.items)
        assertEquals(0,collectLandmarkSnapshot(2,{ it: Long -> it }) { null }.skipped)
    }
    @Test fun entirelyMalformedSnapshotCannotReplaceCache() {
        assertThrows(IllegalArgumentException::class.java) {
            collectLandmarkSnapshot(2,{ it: Long -> it }) { throw InvalidLandmarkRow() }
        }
    }
    @Test fun duplicateValidIdentitiesCannotReplaceCache() {
        assertThrows(IllegalArgumentException::class.java) {
            collectLandmarkSnapshot(2,{ it: Long -> it }) { 10L }
        }
    }
    @Test fun optionalPhotoAllowsOmissionButRejectsInvalidSuppliedPhotos() {
        validateOptionalPhoto(null,null,4)
        validateOptionalPhoto(byteArrayOf(1,2),"image/jpeg",4)
        assertThrows(IllegalArgumentException::class.java) { validateOptionalPhoto(null,"image/jpeg",4) }
        assertThrows(IllegalArgumentException::class.java) { validateOptionalPhoto(byteArrayOf(1),null,4) }
        assertThrows(IllegalArgumentException::class.java) { validateOptionalPhoto(byteArrayOf(),"image/jpeg",4) }
        assertThrows(IllegalArgumentException::class.java) { validateOptionalPhoto(ByteArray(5),"image/jpeg",4) }
        assertThrows(IllegalArgumentException::class.java) { validateOptionalPhoto(byteArrayOf(1),"text/plain",4) }
    }
    @Test fun scoreDisplayDoesNotHideSmallChangesByRounding() {
        assertEquals("30",formatServerScore(30.0))
        assertEquals("27.8",formatServerScore(27.8))
        assertEquals("27.8001",formatServerScore(27.8001))
        assertNotEquals(formatServerScore(0.0001),formatServerScore(0.0002))
    }
}
