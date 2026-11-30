-- Visit Planner — 18-month retention for BOTH tentative plans and actual visits.
-- Run after 11. Re-runnable.
--
-- Rule: the CURRENT month and the 18 calendar months before it are kept (e.g. in Nov 2026: Nov 2026 back to May 2025).
-- Anything older is hidden from users immediately and deleted by a monthly job (pg_cron, 02:00 PKT on the 2nd of each month).
--   * tentative: visit_planners  (+ entries, category targets, holidays by ON DELETE CASCADE)
--   * actual:    visit_actual_plans (+ entries by ON DELETE CASCADE)
--   * vacations: visit_vacations that ended before the window starts
-- Safety: the window can be changed by an admin but never below 12 months; every run (also dry runs) is written to
-- visit_planner_retention_log; admins can preview what would be deleted before it happens.

-- ── 1) settings (single row) + log ────────────────────────────────────
create table if not exists public.visit_planner_retention (
  id         int primary key default 1 check (id = 1),
  months     int not null default 18 check (months between 12 and 60),
  enabled    boolean not null default true,
  updated_at timestamptz not null default now()
);
insert into public.visit_planner_retention (id) values (1) on conflict (id) do nothing;

create table if not exists public.visit_planner_retention_log (
  id                 bigserial primary key,
  ran_at             timestamptz not null default now(),
  dry_run            boolean not null,
  oldest_kept_month  text not null,                 -- 'YYYY-MM': everything before this month was (or would be) deleted
  tentative_deleted  int not null default 0,
  actual_deleted     int not null default 0,
  vacations_deleted  int not null default 0,
  note               text
);
alter table public.visit_planner_retention     enable row level security;   -- no policies: reached only through the functions below
alter table public.visit_planner_retention_log enable row level security;
revoke all on public.visit_planner_retention, public.visit_planner_retention_log from anon, authenticated;

-- ── 2) the window ─────────────────────────────────────────────────────
-- month index = year*12 + (month-1). Returns the OLDEST index that is still kept.
create or replace function public.visit_retention_cutoff() returns int
language sql stable security definer set search_path = public as $$
  select (extract(year from (now() at time zone 'Asia/Karachi'))::int * 12
        + extract(month from (now() at time zone 'Asia/Karachi'))::int - 1) - r.months
    from visit_planner_retention r where r.id = 1;
$$;

-- ── 3) every user: the plans they may still see / download (both kinds, one call) ──
create or replace function public.visit_my_plan_summary()
returns table (kind text, id uuid, year int, month int, status text, visits bigint, updated_at timestamptz)
language sql stable security invoker set search_path = public as $$
  select * from (
    select 'tentative'::text, p.id, p.year::int, p.month::int, p.status,
           (select count(*) from visit_planner_entries e where e.planner_id = p.id and e.entry_type = 'school'), p.updated_at
      from visit_planners p
     where p.user_id = auth.uid() and (p.year * 12 + p.month - 1) >= visit_retention_cutoff()
    union all
    select 'actual'::text, a.id, a.year::int, a.month::int, 'recorded'::text,
           (select count(*) from visit_actual_entries x where x.plan_id = a.id and x.entry_type = 'school'), a.updated_at
      from visit_actual_plans a
     where a.user_id = auth.uid() and (a.year * 12 + a.month - 1) >= visit_retention_cutoff()
  ) s order by 3 desc, 4 desc, 1;
$$;

-- ── 4) the purge ──────────────────────────────────────────────────────
create or replace function public.visit_purge_old_plans(p_dry_run boolean default false) returns jsonb
language plpgsql security definer set search_path = public as $$
declare r visit_planner_retention; cut int; keep_from text; first_kept date; nt int; na int; nv int;
begin
  select * into r from visit_planner_retention where id = 1;
  if not r.enabled and not p_dry_run then
    return jsonb_build_object('skipped', 'retention is switched off');
  end if;
  cut := visit_retention_cutoff();
  first_kept := make_date(cut / 12, (cut % 12) + 1, 1);
  keep_from := to_char(first_kept, 'YYYY-MM');

  select count(*) into nt from visit_planners      where (year * 12 + month - 1) < cut;
  select count(*) into na from visit_actual_plans  where (year * 12 + month - 1) < cut;
  select count(*) into nv from visit_vacations     where end_date < first_kept;

  if not p_dry_run then
    delete from visit_planners     where (year * 12 + month - 1) < cut;
    delete from visit_actual_plans where (year * 12 + month - 1) < cut;
    delete from visit_vacations    where end_date < first_kept;
  end if;

  insert into visit_planner_retention_log (dry_run, oldest_kept_month, tentative_deleted, actual_deleted, vacations_deleted, note)
  values (p_dry_run, keep_from, nt, na, nv, case when p_dry_run then 'preview only — nothing deleted' end);
  return jsonb_build_object('dry_run', p_dry_run, 'oldest_kept_month', keep_from,
                            'tentative_plans', nt, 'actual_plans', na, 'vacations', nv);
end $$;

-- ── 5) admin controls ─────────────────────────────────────────────────
create or replace function public.visit_retention_status() returns jsonb
language plpgsql stable security definer set search_path = public as $$
declare r visit_planner_retention; cut int; first_kept date;
begin
  if not coalesce(is_admin(), false) then raise exception 'Admins only'; end if;
  select * into r from visit_planner_retention where id = 1;
  cut := visit_retention_cutoff(); first_kept := make_date(cut / 12, (cut % 12) + 1, 1);
  return jsonb_build_object(
    'months', r.months, 'enabled', r.enabled, 'oldest_kept_month', to_char(first_kept, 'YYYY-MM'),
    'kept',        jsonb_build_object('tentative', (select count(*) from visit_planners where (year * 12 + month - 1) >= cut),
                                      'actual',    (select count(*) from visit_actual_plans where (year * 12 + month - 1) >= cut)),
    'to_delete',   jsonb_build_object('tentative', (select count(*) from visit_planners where (year * 12 + month - 1) < cut),
                                      'actual',    (select count(*) from visit_actual_plans where (year * 12 + month - 1) < cut),
                                      'vacations', (select count(*) from visit_vacations where end_date < first_kept)),
    'oldest_stored', jsonb_build_object(
        'tentative', (select to_char(make_date(min(year), 1, 1) + ((select min(month) from visit_planners p2 where p2.year = (select min(year) from visit_planners)) - 1) * interval '1 month', 'YYYY-MM') from visit_planners),
        'actual',    (select to_char(make_date(min(year), 1, 1) + ((select min(month) from visit_actual_plans p3 where p3.year = (select min(year) from visit_actual_plans)) - 1) * interval '1 month', 'YYYY-MM') from visit_actual_plans)),
    'recent_runs', coalesce((select jsonb_agg(to_jsonb(l) order by l.ran_at desc) from (select * from visit_planner_retention_log order by ran_at desc limit 5) l), '[]'::jsonb));
end $$;

create or replace function public.visit_retention_set(p_months int, p_enabled boolean) returns void
language plpgsql security definer set search_path = public as $$
begin
  if not coalesce(is_admin(), false) then raise exception 'Admins only'; end if;
  if p_months < 12 or p_months > 60 then raise exception 'Retention must be between 12 and 60 months'; end if;
  update visit_planner_retention set months = p_months, enabled = coalesce(p_enabled, enabled), updated_at = now() where id = 1;
end $$;

-- dry run by default: deleting needs an explicit p_dry_run => false
create or replace function public.visit_retention_run_now(p_dry_run boolean default true) returns jsonb
language plpgsql security definer set search_path = public as $$
begin
  if not coalesce(is_admin(), false) then raise exception 'Admins only'; end if;
  return visit_purge_old_plans(p_dry_run);
end $$;

-- ── 6) privileges ─────────────────────────────────────────────────────
revoke all on function public.visit_retention_cutoff(), public.visit_my_plan_summary(), public.visit_purge_old_plans(boolean),
  public.visit_retention_status(), public.visit_retention_set(int, boolean), public.visit_retention_run_now(boolean) from public, anon, authenticated;
grant execute on function public.visit_retention_cutoff(), public.visit_my_plan_summary() to authenticated;
grant execute on function public.visit_retention_status(), public.visit_retention_set(int, boolean), public.visit_retention_run_now(boolean) to authenticated;
grant execute on function public.visit_purge_old_plans(boolean) to service_role;

-- ── 7) monthly schedule (only if the pg_cron extension is installed; otherwise run visit_retention_run_now(false) as admin) ──
do $$
begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.unschedule(jobid) from cron.job where jobname = 'visit-planner-retention';
    perform cron.schedule('visit-planner-retention', '0 21 1 * *', 'select public.visit_purge_old_plans(false)');   -- 21:00 UTC on the 1st = 02:00 PKT on the 2nd
  else
    raise notice 'pg_cron is not installed: schedule public.visit_purge_old_plans(false) monthly yourself, or run visit_retention_run_now(false) as admin.';
  end if;
end $$;
