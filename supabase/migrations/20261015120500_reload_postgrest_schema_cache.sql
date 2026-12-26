-- Copyright MetoChat contributors.
-- Refresh PostgREST's schema cache after the group RPC migration.
-- This does not modify application data or database objects.
notify pgrst, 'reload schema';
