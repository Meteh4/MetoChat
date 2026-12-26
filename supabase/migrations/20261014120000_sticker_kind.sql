-- Copyright MetoChat contributors.
-- =============================================================================================
-- Sticker messages, part 1 of 2: the new message kind.
--
-- A sticker is a small image shown without a bubble. It is either uploaded by the user (one
-- image file in the message's own folder) or one of the stickers bundled with the app, which is
-- named by the body (no file). Part 2 (20261014120100_sticker_messages.sql) teaches
-- `send_message` about it.
--
-- A new enum value cannot be used in the transaction that adds it, so everything that refers to
-- it is in the next migration.
-- =============================================================================================

alter type public.message_kind add value if not exists 'sticker' after 'audio_file';
