-- Private schools: a column for the registration number fetched from PEPRIS.
--
-- !! ALREADY APPLIED on the live project bnvrblekeppkpvcjjpli. !!
-- !! Do NOT run this as a new migration there — verify with:
--    select column_name, data_type, is_nullable
--      from information_schema.columns
--     where table_schema = 'public' and table_name = 'private_schools'
--       and column_name = 'pepris_registration_no';
-- The file is kept here only so a fresh/staging database can be brought to
-- the same schema. It is written to be safe to re-run (IF NOT EXISTS).
--
-- Why a second column: a private school has two different identifiers and
-- they were being conflated.
--   registration_no        — the EMIS code, as printed on the PEPRIS
--                            certificate. Its on-screen label used to be
--                            "Registeration No" and is now
--                            "EMIS code on PEPRIS Certificate" (a label
--                            change only: no stored value was touched,
--                            no district/tehsil/markaz value was touched).
--   pepris_registration_no — the school's registration number on the PEPRIS
--                            portal, which is not necessarily the EMIS code.
--                            Filled in from the fetched value; nullable, so
--                            every existing row simply reads as unknown.
--
-- Deliberately NOT part of this change (open decisions, see the PR):
--   * no unique constraint / index on pepris_registration_no — duplicate
--     detection still runs on school name and the EMIS code, and a number
--     match on its own must never merge two records;
--   * no backfill from registration_no — they are different identifiers.
--
-- No RLS change: the column lives on private_schools and inherits that
-- table's existing policies (anon EXECUTE was revoked on the RPCs; see
-- supabase/security/2026-12-16_revoke_anon_execute.sql).

alter table public.private_schools
  add column if not exists pepris_registration_no text;

comment on column public.private_schools.pepris_registration_no is
  'Registeration No as fetched from PEPRIS — distinct from registration_no (the EMIS code on the PEPRIS certificate). Nullable: not yet fetched.';
