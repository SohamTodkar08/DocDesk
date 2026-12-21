package com.docdesk

import org.junit.Assert.assertEquals
import org.junit.Test

class CsvTest {
    @Test fun preservesRaggedRowsAndQuotedValues() {
        val input = listOf(listOf("name", "notes"), listOf("A, B", "Line 1\n\"Line 2\""), listOf(""))
        assertEquals(input, Csv.read(Csv.write(input)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnclosedQuote() {
        Csv.read("A,\"unfinished")
    }

    @Test fun convertsSpreadsheetAddresses() {
        for (row in listOf(0, 20, 999)) {
            for (column in listOf(0, 25, 26, 701, 16383)) {
                assertEquals(row to column, coordinates(address(row, column)))
            }
        }
    }
}
