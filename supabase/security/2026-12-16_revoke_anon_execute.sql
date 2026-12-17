-- Applied to the main Supabase project on 16 Dec 2026 (migration "revoke_anon_execute_on_security_definer_functions").
-- Signed-out (anon) users keep EXECUTE only on get_login_email (needed to sign in) and on the helper functions
-- used inside row-level-security policies that anon requests can evaluate.
-- Signed-in users (authenticated) and service_role keep access to everything.
DO $$
DECLARE r record;
BEGIN
  FOR r IN
    SELECT p.oid::regprocedure AS sig
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public'
      AND p.prokind = 'f'
      AND p.prosecdef
      AND p.proname NOT IN (
        'get_login_email',
        'fn_jurisdiction_visible', 'fund_row_visible', 'is_aeo_user',
        'is_tehsil_rep', 'is_tehsil_representative'
      )
      AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
  LOOP
    EXECUTE format('REVOKE EXECUTE ON FUNCTION %s FROM PUBLIC, anon', r.sig);
    EXECUTE format('GRANT EXECUTE ON FUNCTION %s TO authenticated, service_role', r.sig);
  END LOOP;
END $$;

-- Rollback for one function:  GRANT EXECUTE ON FUNCTION public.<name>(<args>) TO anon;
-- Still to do in the Supabase dashboard: delete edge functions cert-recovery-scan-temp and hr-diag-tmp;
-- turn on leaked-password protection (Auth settings).
