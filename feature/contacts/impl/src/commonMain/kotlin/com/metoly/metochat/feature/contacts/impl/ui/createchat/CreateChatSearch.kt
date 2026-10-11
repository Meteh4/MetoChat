package com.metoly.metochat.feature.contacts.impl.ui.createchat

internal fun normalizeFriendSearchQuery(query: String): String = query.trim().removePrefix("@").trim()

internal fun filterFriends(friends: List<FriendOptionUi>, query: String): List<FriendOptionUi> {
    val normalizedQuery = normalizeFriendSearchQuery(query)
    if (normalizedQuery.isBlank()) return friends.toList()

    return friends.filter { friend ->
        friend.contact.nickname.contains(normalizedQuery, ignoreCase = true) ||
            friend.contact.fullName?.contains(normalizedQuery, ignoreCase = true) == true
    }
}
