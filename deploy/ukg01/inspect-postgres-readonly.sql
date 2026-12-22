-- Run only against an independently authenticated and approved TEST clone.
-- This is metadata observation, not a credential/endpoint proof or write admission.
BEGIN TRANSACTION READ ONLY;
SET LOCAL statement_timeout = '3s';
SET LOCAL lock_timeout = '1s';
SELECT current_user = session_user AND r.rolcanlogin AND NOT r.rolsuper
       AND NOT r.rolbypassrls AND NOT r.rolcreaterole AND NOT r.rolcreatedb
       AND current_setting('row_security') = 'on' AS restricted_principal,
       NOT pg_catalog.has_schema_privilege(current_user, 'public', 'CREATE') AS cannot_create,
       NOT EXISTS (SELECT 1 FROM pg_catalog.pg_class c
                   JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                   WHERE n.nspname='public' AND c.relkind IN ('r','p')
                     AND pg_catalog.pg_has_role(current_user,c.relowner,'MEMBER')) AS not_table_owner
FROM pg_catalog.pg_roles r WHERE r.rolname=current_user;
SELECT count(*) AS public_tables,
       count(*) FILTER (WHERE c.relrowsecurity AND c.relforcerowsecurity) AS forced_rls_tables
FROM pg_catalog.pg_class c
JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p');
ROLLBACK;
