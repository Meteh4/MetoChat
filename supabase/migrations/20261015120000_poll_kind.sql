-- Copyright MetoChat contributors.
-- =============================================================================================
-- Polls, part 1 of 2: the `poll` message kind.
--
-- `alter type ... add value` cannot run in a transaction that uses the new value, so it is
-- its own migration: 20261015120100_polls.sql uses it.
-- =============================================================================================

alter type public.message_kind add value if not exists 'poll' after 'sticker';
