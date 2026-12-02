\set ON_ERROR_STOP on
\getenv infrastructure_password INFRASTRUCTURE_DB_PASSWORD
\getenv policy_password POLICY_DB_PASSWORD
\getenv planning_password PLANNING_DB_PASSWORD
\getenv execution_password EXECUTION_DB_PASSWORD

SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD %L', role, password)
FROM (VALUES
    ('infrastructure', :'infrastructure_password'),
    ('policy', :'policy_password'),
    ('planning', :'planning_password'),
    ('execution', :'execution_password')
) AS credentials(role, password)
\gexec

SELECT format('CREATE DATABASE %I OWNER %I', role || '_db', role)
FROM (VALUES ('infrastructure'), ('policy'), ('planning'), ('execution')) AS owners(role)
\gexec

REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
REVOKE ALL ON DATABASE infrastructure_db, policy_db, planning_db, execution_db FROM PUBLIC;
