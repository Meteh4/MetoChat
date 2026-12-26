-- Copyright MetoChat contributors.
-- =============================================================================================
-- Audio file messages (ADR 0009), part 1 of 2: the new message kind.
--
-- `audio` stays what it has always been, a voice message recorded in the app. `audio_file` is a
-- picked audio file (music, a recording from another app): it keeps its file name, may carry a
-- caption, and its duration is optional (not every file reports one).
--
-- A new enum value cannot be used in the transaction that adds it, so everything that refers to
-- it is in the next migration (20261012120100_audio_file_messages.sql).
-- =============================================================================================

alter type public.message_kind add value if not exists 'audio_file' after 'audio';
