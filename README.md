# Brian-Kamanga-Group-Information-Management-System

## Database CRUD workspace

The Spring Boot backend serves a database explorer at `http://localhost:8090/`.
It discovers configured database tables and provides paginated record browsing,
create, edit, and delete operations. Tables are grouped under collapsible
database schemas. With no schema selected, the main workspace shows colored
cards for each schema group; selecting one shows that schema's table cards, and
**All groups** returns to the group cards. The records-in-view metric totals the
records across the visible tables, or just the selected schema. Group and table
labels can be renamed, or items removed from the explorer and restored later;
these organization changes are saved in the current browser and never alter
database objects or records. Use **Customize** in the app to change the accent
and surface colors, density, background image, and logo; appearance preferences
are also saved in the current browser.

### Configure and run

Set the connection values as environment variables before starting the backend:
- `DATABASE_URL` — JDBC URL for the database
- `DATABASE_USERNAME` — SQL Server login
- `DATABASE_PASSWORD` — SQL Server password
- `CRUD_ALLOWED_TABLES` — comma-separated, fully qualified table names such as
  `dbo.Employee,dbo.Department`; use `*` only when every table should be
  available
- `BOOTSTRAP_ADMIN_USERNAME` — initial admin username (defaults to
  `briankamanga`)
- `BOOTSTRAP_ADMIN_PASSWORD` — required only when creating the first app user;
  use a unique password of at least 12 characters
- `SESSION_COOKIE_SECURE` — set to `true` when serving over HTTPS in production

For example, set those variables in your IDE run configuration, deployment
environment, or local shell, then run:

```sh
cd briankamangagroup-information-management-system-backend
./mvnw spring-boot:run
```

On the first start with no app accounts, the backend creates the configured
bootstrap user and the protected `super_user_role`, which receives all
permissions. Store the bootstrap password only in the runtime environment, not
in source code or a terminal command. On macOS, enter it without displaying it:

```sh
read -s BOOTSTRAP_ADMIN_PASSWORD
export BOOTSTRAP_ADMIN_PASSWORD
```

Sign in at `http://localhost:8090/login.html`. The **Users & roles** page lets
authorized admins create users, reset passwords, manage roles, and assign
permissions. Users can change their own password while signed in; admins can
reset forgotten passwords. Passwords are stored as BCrypt hashes. Role changes
take effect on the user's next request.
Reload an open page to refresh which controls are shown after changing the
signed-in user's own permissions.

The CRUD API is disabled for all tables until `CRUD_ALLOWED_TABLES` is
configured. Tables without a primary key are read-only. Create/edit operations
populate matching `created_by`, `created_date`, `modified_by`, and
`modified_date` fields automatically. Activate/deactivate controls are shown
for tables with a primary key, an `is_active` BIT field, and nullable
`deactivated_by`/`deactivated_date` fields.

The backend's existing Hibernate `ddl-auto=update` setting creates the new
security tables and may also update mapped database tables on startup. Review
and back up the database before deploying. Keep production behind HTTPS and a
trusted network boundary; set `SESSION_COOKIE_SECURE=true` in that environment.
Rotate any credentials that have been shared or stored in source history.
