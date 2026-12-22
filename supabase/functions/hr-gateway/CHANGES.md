# hr-gateway (main project bnvrblekeppkpvcjjpli)
v17, 2026-12-22: added `rpc: staff_transfer_in_privileged` (Transfer In).
- Destination school is looked up from public_schools/private_schools (never trusted from the client).
- Allowed for Admins, or Editors whose scope covers the destination (including secondary schools allocated to their markaz).
- Runs the HR-project function under an Admin id for jurisdiction-limited Editors; the real caller name is stamped on the audit fields.
- HR project function: public.staff_transfer_in_privileged(...) — EXECUTE granted to service_role only.
