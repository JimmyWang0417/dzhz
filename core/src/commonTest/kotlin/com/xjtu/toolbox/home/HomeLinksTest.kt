package com.xjtu.toolbox.home

import com.xjtu.toolbox.library.LastSeat
import com.xjtu.toolbox.library.LibraryLastSeat
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeLinksTest {
    @Test
    fun cardLinksOpenTheirPagesAndUnknownOnesAreIgnored() {
        assertEquals(AppRoute.EmptyRoom, openHomeLink("app:${AppRoute.EmptyRoom.id}"))
        assertEquals(AppRoute.CommunityPost(7), openHomeLink("app:${AppRoute.CommunityPost(7).id}"))
        assertEquals(AppRoute.Library, openHomeLink(LibraryLastSeat.link(LastSeat("xq", "north2", "A12"), "A13")))
        assertEquals(AppRoute.Browser("https://example.com/a"), openHomeLink("https://example.com/a"))
        assertNull(openHomeLink("tel:82668110"))
        assertNull(openHomeLink("app:no_such_page"))
    }
}
