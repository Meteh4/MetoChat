@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.MentionMember
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals

class MessageMentionsTest {

    private val ada = MentionMember(id = UserId("ada"), displayName = "Ada Lovelace", username = "ada")
    private val grace = MentionMember(id = UserId("grace"), displayName = "Grace Hopper", username = "grace")
    private val handleOnly = MentionMember(id = UserId("linus"), displayName = null, username = "linus")
    private val members = listOf(ada, grace, handleOnly)

    @Test
    fun aNameAfterAtIsAMention() {
        assertEquals(
            listOf(ada.id, grace.id),
            MessageMentions.mentionedUserIds("Morning @Ada Lovelace and @Grace Hopper", members),
        )
    }

    @Test
    fun theHandleMentionsAMemberWithoutADisplayName() {
        assertEquals(listOf(handleOnly.id), MessageMentions.mentionedUserIds("ping @linus", members))
    }

    @Test
    fun matchingIgnoresCase() {
        assertEquals(listOf(ada.id), MessageMentions.mentionedUserIds("@ada lovelace can you look?", members))
    }

    @Test
    fun theLongestNameWins() {
        val ali = MentionMember(id = UserId("ali"), displayName = "Ali", username = "ali")
        val alina = MentionMember(id = UserId("alina"), displayName = "Alina", username = "alina")
        assertEquals(
            listOf(alina.id),
            MessageMentions.mentionedUserIds("@Alina, are you there?", listOf(ali, alina)),
        )
    }

    @Test
    fun aNameMustEndAtAWordBoundary() {
        val ali = MentionMember(id = UserId("ali"), displayName = "Ali", username = "ali")
        // "@Alice" is not the member "Ali", and "@Ali2" is not a mention of "Ali" either.
        assertEquals(emptyList(), MessageMentions.mentionedUserIds("@Alice and @Ali2", listOf(ali)))
    }

    @Test
    fun anAddressIsNotAMention() {
        assertEquals(emptyList(), MessageMentions.mentionedUserIds("write to me@ada.app", members))
    }

    @Test
    fun theAtCanStartTheText() {
        assertEquals(listOf(grace.id), MessageMentions.mentionedUserIds("@Grace Hopper hi", members))
    }

    @Test
    fun punctuationBeforeTheAtIsFine() {
        assertEquals(listOf(ada.id), MessageMentions.mentionedUserIds("(@Ada Lovelace)", members))
    }

    @Test
    fun theSameMemberTwiceIsOneMention() {
        assertEquals(
            listOf(ada.id),
            MessageMentions.mentionedUserIds("@Ada Lovelace, @Ada Lovelace?", members),
        )
    }

    @Test
    fun aSharedDisplayNameFallsBackToTheUniqueHandle() {
        val first = MentionMember(id = UserId("first"), displayName = "Alex", username = "alex_one")
        val second = MentionMember(id = UserId("second"), displayName = "Alex", username = "alex_two")
        val both = listOf(first, second)
        assertEquals(emptyList(), MessageMentions.mentionedUserIds("@Alex hi", both))
        assertEquals(listOf(first.id), MessageMentions.mentionedUserIds("@alex_one hi", both))
        assertEquals(listOf(second.id), MessageMentions.mentionedUserIds("@alex_two hi", both))
    }

    @Test
    fun aDisplayNameThatIsAnotherMembersHandleFallsBackToTheHandle() {
        // "Ada" as a display name and "@ada" as a handle would both answer to "@Ada": the parser
        // takes whichever participant comes first, which may be the wrong person.
        val named = MentionMember(id = UserId("named"), displayName = "Ada", username = "ada_one")
        val handle = MentionMember(id = UserId("handle"), displayName = null, username = "ada")
        val members = listOf(named, handle)

        val names = MessageMentions.mentionNames(members)
        assertEquals("ada_one", names.getValue(named.id))
        assertEquals("ada", names.getValue(handle.id))
        assertEquals(names.values.map { it.lowercase() }.distinct(), names.values.map { it.lowercase() })

        assertEquals(listOf(named.id), MessageMentions.mentionedUserIds("@ada_one hi", members))
        assertEquals(listOf(handle.id), MessageMentions.mentionedUserIds("@ada hi", members))
    }

    @Test
    fun aOneLetterNameIsWrittenAsTheHandle() {
        // The picker must insert something the parser finds again: one letter is not worth
        // matching in running text, so the member is addressed by the unique handle.
        val short = MentionMember(id = UserId("short"), displayName = "A", username = "ada_two")
        val names = MessageMentions.mentionNames(listOf(short))

        assertEquals("ada_two", names.getValue(short.id))
        assertEquals(listOf(short.id), MessageMentions.mentionedUserIds("@ada_two hi", listOf(short)))
        assertEquals(emptyList(), MessageMentions.mentionedUserIds("@A hi", listOf(short)))
    }

    @Test
    fun theSenderIsNeverMentioned() {
        assertEquals(
            emptyList(),
            MessageMentions.mentionedUserIds("@Ada Lovelace", members, viewerId = ada.id),
        )
    }

    @Test
    fun aDirectChatWhoseMembersAreNotLoadedMentionsNobody() {
        assertEquals(emptyList(), MessageMentions.mentionedUserIds("@Ada Lovelace", emptyList()))
    }

    @Test
    fun mentionsKeepTheOrderTheyAppearIn() {
        assertEquals(
            listOf(grace.id, ada.id),
            MessageMentions.mentionedUserIds("@Grace Hopper then @Ada Lovelace", members),
        )
    }

    @Test
    fun theLimitMatchesTheServer() {
        val crowd = (1..MessageMentions.MAX_MENTIONS + 5).map { index ->
            MentionMember(id = UserId("user-$index"), displayName = "Member Number $index", username = "member$index")
        }
        val text = crowd.joinToString(" ") { "@${it.displayName}" }
        assertEquals(MessageMentions.MAX_MENTIONS, MessageMentions.mentionedUserIds(text, crowd).size)
    }
}
