-- One database and one login role per service. Each role owns only its own database, and PUBLIC may not connect to
-- it, so a service cannot read the data of another one. The psql variables are set by init-databases.sh; no password
-- is stored here. ingestion-service keeps no relational data and therefore has no database.
\set ON_ERROR_STOP on

CREATE ROLE incident LOGIN PASSWORD :'incident_password';
CREATE DATABASE incident OWNER incident;
REVOKE ALL ON DATABASE incident FROM PUBLIC;

CREATE ROLE diagnosis LOGIN PASSWORD :'diagnosis_password';
CREATE DATABASE diagnosis OWNER diagnosis;
REVOKE ALL ON DATABASE diagnosis FROM PUBLIC;

CREATE ROLE remediation LOGIN PASSWORD :'remediation_password';
CREATE DATABASE remediation OWNER remediation;
REVOKE ALL ON DATABASE remediation FROM PUBLIC;

CREATE ROLE notification LOGIN PASSWORD :'notification_password';
CREATE DATABASE notification OWNER notification;
REVOKE ALL ON DATABASE notification FROM PUBLIC;

-- Inside each database, the schema that Flyway and JPA of the service use.
\connect incident
CREATE SCHEMA incident AUTHORIZATION incident;
\connect diagnosis
CREATE SCHEMA diagnosis AUTHORIZATION diagnosis;
\connect remediation
CREATE SCHEMA remediation AUTHORIZATION remediation;
\connect notification
CREATE SCHEMA notification AUTHORIZATION notification;
