package com.metoly.metochat.feature.contacts.impl.ui.createchat

import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlin.test.Test
import kotlin.test.assertEquals

class CreateChatSearchTest {

    private val friends = listOf(
        FriendOptionUi(
            contact = ContactUi(
                id = "alex-id",
                nickname = "@alexrivera",
                fullName = "Alex Rivera",
                avatarUrl = null,
            ),
            isOnline = true,
        ),
        FriendOptionUi(
            contact = ContactUi(
                id = "sam-id",
                nickname = "@samlee",
                fullName = "Sam Lee",
                avatarUrl = null,
            ),
            isOnline = false,
        ),
    )

    @Test
    fun blankSearchReturnsAllFriends() {
        assertEquals(friends, filterFriends(friends, "  "))
    }

    @Test
    fun searchMatchesNicknameCaseInsensitivelyAndAcceptsAtPrefix() {
        assertEquals(listOf(friends.first()), filterFriends(friends, "  @ALEX  "))
    }

    @Test
    fun searchMatchesFullNameCaseInsensitively() {
        assertEquals(listOf(friends.first()), filterFriends(friends, "rIvErA"))
    }

    @Test
    fun unmatchedSearchReturnsNoFriends() {
        assertEquals(emptyList<FriendOptionUi>(), filterFriends(friends, "unknown"))
    }
}
