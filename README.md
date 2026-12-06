# Brian-Kamanga-Group-Information-Management-System

## Database CRUD workspace

The Spring Boot backend serves a database explorer at `http://localhost:8090/`.
It discovers configured database tables and provides paginated record browsing,
create, edit, and delete operations. Tables are grouped under collapsible
database schemas. Group and table labels can be renamed, or items removed from
the explorer and restored later; these organization changes are saved in the
current browser and never alter database objects or records. Use **Customize**
in the app to change the accent and surface colors, density, background image,
and logo; appearance preferences are also saved in the current browser.

### Configure and run

Set the connection values as environment variables before starting the backend:

- `jdbc:sqlserver://sqlsrv-bkg-dev-gwc-01.database.windows.net:1433;database=sqldb-bkg-dev-gwc-basic-01;encrypt=true;trustServerCertificate=false;hostNameInCertificate=*.database.windows.net;loginTimeout=30;` — JDBC URL for the database
- `briankamanga@sqlsrv-bkg-dev-gwc-01`
- `dexter1983_BKMD`
- `*` — comma-separated, fully qualified table names such as
  `dbo.Employee,dbo.Department`; use `*` only when every table should be
  available

For example, set those variables in your IDE run configuration, deployment
environment, or local shell, then run:

```sh
cd briankamangagroup-information-management-system-backend
./mvnw spring-boot:run
```

The CRUD API is intentionally disabled for all tables until
`CRUD_ALLOWED_TABLES` is configured. Tables without a primary key can be viewed
but not changed. Keep this application behind a trusted network/authentication
boundary; the generated CRUD endpoints do not implement user sign-in or roles.

The database password that was previously stored in the application properties
should be rotated in Azure. Keep the replacement only in your runtime
environment; database credentials are never entered into the browser UI.
