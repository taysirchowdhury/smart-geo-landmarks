package com.cse489.smartlandmarks

import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    private fun item(id: Long, score: Double) = Landmark(id,"Landmark $id",23.0,90.0,null,score,0,null)
    @Test fun coordinates() {
        assertTrue(validCoordinates(23.7,90.4))
        assertFalse(validCoordinates(91.0,90.0))
        assertFalse(validCoordinates(23.0,Double.NaN))
        assertFalse(validCoordinates(23.0,181.0))
    }
    @Test fun filterAndSort() {
        val items = listOf(item(1,5.0),item(2,15.5),item(3,-1.0))
        assertEquals(listOf(2L,1L),filterLandmarks(items,5.0,true).map { it.id })
        assertEquals(listOf(3L,1L,2L),filterLandmarks(items,null,false).map { it.id })
        assertTrue(filterLandmarks(items,100.0,true).isEmpty())
    }
}
