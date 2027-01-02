-- ══════════════════════════════════════════════════════════════════════════
--  PEPRIS SYNC — fetch runs, fetched rows, match decisions, finalization
--  Private Schools > "Fetch from PEPRIS"
-- ══════════════════════════════════════════════════════════════════════════
--  APPLIED to bnvrblekeppkpvcjjpli on 2027-01-02 as the migration
--  "pepris_sync_tables" (verified afterwards: 3 tables, RLS enabled, one
--  admin-only policy each, private_schools +4 columns, 0 school rows touched).
--  Kept here so a fresh/staging database can be brought to the same schema;
--  every statement is idempotent (IF NOT EXISTS / DROP POLICY IF EXISTS).
--
--  WHY THESE TABLES EXIST
--  ───────────────────────
--  The admin's requirement: start a fetch for a district + tehsil, let name
--  matching run when it finishes, keep and show the names that came back from
--  PEPRIS, finalize school by school — and be able to CLOSE THE WORK AND START
--  VERIFYING AGAIN without losing anything. That needs the fetched data and the
--  review decisions to live server-side, not in page memory:
--
--    pepris_fetch_runs    one fetch + match session (status, counts, resume point)
--    pepris_school_rows   the raw PEPRIS records, exactly as received  = BACKUP
--    pepris_matches       one row per fetched school: how it matched, and what
--                         the reviewer decided (pending / finalized / skipped)
--
--  pepris_school_rows keeps the ORIGINAL text, so a re-run can be diffed against
--  what was there before, and a mistaken finalization can be traced back to the
--  source row. Nothing here rewrites the school's own record: private_schools is
--  touched only when a match is FINALIZED, and only with the columns below.
--
--  RULES THIS SCHEMA ENCODES (agreed with the admin)
--  ─────────────────────────────────────────────────
--   1. Stored district / tehsil / markaz_name are NEVER changed by this feature.
--      pepris_district / pepris_tehsil are kept as SEPARATE fetched columns, so
--      the fetched value can be shown next to the stored one without replacing it.
--   2. Matching key is normalized name + district + tehsil. The public PEPRIS list
--      has no markaz column, so markaz cannot participate in the match — recorded
--      here so nobody later assumes it was checked.
--   3. A registration number match alone is never a match (match_kind below has no
--      'reg_no' value at all — the shape of the data forbids what the rules forbid).
--   4. Fuzzy name matches exist only within the same district AND tehsil, and are
--      always surfaced for a human: status stays 'pending' until finalized.
--   5. Nothing reaches private_schools without an explicit finalize.

-- ── 1. One fetch + verification session ─────────────────────────────────────
create table if not exists public.pepris_fetch_runs (
  id               uuid primary key default gen_random_uuid(),
  district         text not null,
  tehsil           text not null,
  -- how the data got in: 'portal' (Edge Function → PEPRIS) | 'paste' | 'upload'
  source           text not null default 'portal',
  -- fetching → matching → review → done | failed | aborted
  status           text not null default 'fetching',
  rows_fetched     integer not null default 0,
  rows_matched     integer not null default 0,   -- matched exact or fuzzy to an existing school
  rows_unmatched   integer not null default 0,   -- PEPRIS has it, portal does not
  rows_finalized   integer not null default 0,
  rows_skipped     integer not null default 0,
  error            text,
  started_by       uuid references public.app_users (id),
  started_at       timestamptz not null default now(),
  finished_at      timestamptz,
  updated_at       timestamptz not null default now(),
  constraint pepris_fetch_runs_district_chk check (btrim(district) <> ''),
  constraint pepris_fetch_runs_tehsil_chk   check (btrim(tehsil)   <> ''),
  constraint pepris_fetch_runs_source_chk   check (source in ('portal', 'paste', 'upload')),
  constraint pepris_fetch_runs_status_chk   check (status in
    ('fetching', 'matching', 'review', 'done', 'failed', 'aborted'))
);
comment on table public.pepris_fetch_runs is
  'One PEPRIS fetch + verification session for a district/tehsil. Survives closing the tab so the admin can resume verifying later.';

-- ── 2. The raw fetched records — this is the backup ─────────────────────────
create table if not exists public.pepris_school_rows (
  id            uuid primary key default gen_random_uuid(),
  run_id        uuid not null references public.pepris_fetch_runs (id) on delete cascade,
  -- exactly the columns the public PEPRIS list publishes
  pepris_school_name        text,
  pepris_registration_no    text,
  pepris_school_level       text,
  pepris_school_gender      text,
  pepris_license_valid_till date,
  pepris_district           text,
  pepris_tehsil             text,
  pepris_address            text,
  -- unmodified line/JSON as received, so a re-parse never needs another fetch
  raw           jsonb,
  fetched_at    timestamptz not null default now()
);
create index if not exists pepris_school_rows_run_idx on public.pepris_school_rows (run_id);
comment on table public.pepris_school_rows is
  'Raw PEPRIS records as fetched (backup). Never edited in place: a re-run inserts a new run_id.';

-- ── 3. One row per fetched school: what it matched, and the decision ────────
create table if not exists public.pepris_matches (
  id             uuid primary key default gen_random_uuid(),
  run_id         uuid not null references public.pepris_fetch_runs (id) on delete cascade,
  source_row_id  uuid not null references public.pepris_school_rows (id) on delete cascade,
  -- the portal school this fetch was pointed at; NULL = not in the portal yet
  school_unique_id text,
  -- exact   = normalized name + district + tehsil all agree
  -- fuzzy   = name similar, and only ever within the same district + tehsil
  -- none    = nothing comparable; reviewer decides
  match_kind     text not null default 'none',
  score          numeric(4,3),          -- 0.000–1.000 for fuzzy, NULL for exact/none
  -- pending = waiting for a human; finalized = written to private_schools;
  -- skipped = reviewer said no; new_school = reviewer chose to create it
  status         text not null default 'pending',
  decided_by     uuid references public.app_users (id),
  decided_at     timestamptz,
  note           text,                  -- reviewer comment, e.g. why it was skipped
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now(),
  constraint pepris_matches_one_row_per_source unique (run_id, source_row_id),
  constraint pepris_matches_kind_chk   check (match_kind in ('exact', 'fuzzy', 'none')),
  constraint pepris_matches_status_chk check (status in ('pending', 'finalized', 'skipped', 'new_school')),
  -- a fuzzy match is only ever allowed inside one district + tehsil; the
  -- 'none' kind carries no claim about location at all
  constraint pepris_matches_fuzzy_needs_school check (
    match_kind <> 'fuzzy' or school_unique_id is not null
  )
);
create index if not exists pepris_matches_run_idx      on public.pepris_matches (run_id, status);
create index if not exists pepris_matches_school_idx   on public.pepris_matches (school_unique_id);
comment on column public.pepris_matches.match_kind is
  'exact | fuzzy | none — deliberately no "registration number" value: a number match alone must never identify a school.';

-- ── 4. What finalize writes back onto private_schools ──────────────────────
-- Only fetched PEPRIS facts, in their own columns. The school's existing
-- district/tehsil/markaz_name are not touched, and no existing value is
-- overwritten by this feature — that guard lives in the app (js/pepris-sync.js
-- fills blanks only unless the admin explicitly overrides a field).
alter table public.private_schools
  add column if not exists pepris_school_name         text,
  add column if not exists pepris_license_valid_till  date,
  add column if not exists pepris_matched_at          timestamptz,
  add column if not exists pepris_run_id              uuid;
comment on column public.private_schools.pepris_school_name is
  'School name exactly as published by PEPRIS — kept alongside school_name, never replacing it.';
comment on column public.private_schools.pepris_run_id is
  'pepris_fetch_runs row that last wrote to this school (traceability back to the raw fetched record).';

-- ── 5. Access ──────────────────────────────────────────────────────────────
alter table public.pepris_fetch_runs  enable row level security;
alter table public.pepris_school_rows enable row level security;
alter table public.pepris_matches     enable row level security;

-- Admin only. The requirement is explicit: this whole feature is admin-driven,
-- and only an admin finalizes. Anyone else can read nothing at all.
--
-- Verified against the live schema rather than assumed: the helpers that exist
-- here are is_admin() / is_editor() / staff_in_user_scope() /
-- fn_jurisdiction_visible(), and the existing private_schools policies are
-- written "to public" with those predicates — so these follow the same shape.
-- There is no current_user_role()/current_user_id() function on this project;
-- started_by / decided_by are therefore nullable and filled by the app, not
-- derived from a DB helper.
drop policy if exists pepris_admin_all_runs on public.pepris_fetch_runs;
create policy pepris_admin_all_runs on public.pepris_fetch_runs
  for all to public
  using (is_admin())
  with check (is_admin());

drop policy if exists pepris_admin_all_rows on public.pepris_school_rows;
create policy pepris_admin_all_rows on public.pepris_school_rows
  for all to public
  using (is_admin())
  with check (is_admin());

drop policy if exists pepris_admin_all_matches on public.pepris_matches;
create policy pepris_admin_all_matches on public.pepris_matches
  for all to public
  using (is_admin())
  with check (is_admin());

-- private_schools keeps its existing policies; finalize is a normal update by an
-- admin, which those policies already allow inside the admin's scope.
