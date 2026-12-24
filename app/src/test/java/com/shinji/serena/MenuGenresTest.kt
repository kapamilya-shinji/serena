package com.shinji.serena

import com.kapamilya.serena.menu.MenuGenres
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuGenresTest {
    @Test fun everyItemIsInExactlyOneGenre() {
        assertEquals(emptyList<String>(), MenuGenres.problems())
        assertEquals(70, MenuGenres.KEYS.size)
        assertEquals(70, MenuGenres.GENRES.sumOf { it.keys.size })
    }

    @Test fun defaultFavoritesAreRealItems() {
        assertEquals(5, MenuGenres.DEFAULT_FAVORITES.size)
        assertTrue(MenuGenres.DEFAULT_FAVORITES.all { it in MenuGenres.KEYS })
    }
}
