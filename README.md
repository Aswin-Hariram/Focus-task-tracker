# Focus — Personal Productivity Tracker

Focus is a server-rendered productivity application for planning tasks, recording progress, managing supporting files and links, reviewing overdue work, and measuring completion trends.

## Included features

- Dashboard with real task counts, today’s work, completion rate, and overdue preview.
- Daily three-column Kanban board with date navigation and category filtering.
- Task creation, editing, archiving, searching, priority, deadlines, and status changes.
- Progress timeline with reminder notes and retained completion details.
- Local file attachments with type validation.
- Validated HTTP/HTTPS reference links.
- Completed-task history, overdue views, category management, analytics, and CSV export.
- Responsive Custom Enterprise UI built with Thymeleaf, Bootstrap 5, custom CSS, and vanilla JavaScript.
- Flyway-managed schema, project-bundled native PostgreSQL, and H2 only for isolated automated tests.

## Requirements

- JDK 17
- Maven 3.8+

## Run locally

The application includes native PostgreSQL binaries and starts its own PostgreSQL process automatically. No Docker or separate PostgreSQL installation is required.

```bash
mvn clean test
mvn -pl productivity-app -am spring-boot:run
```

To run **without the board module** (or without other optional feature modules):

```bash
# Run without productivity-board:
mvn -pl productivity-app -am spring-boot:run -Dwithout-board

# Run without any optional feature modules (board, overdue, history, analytics):
mvn -pl productivity-app -am spring-boot:run -Dwithout-board -Dwithout-overdue -Dwithout-history -Dwithout-analytics
```

Open [http://localhost:8484](http://localhost:8484). New workspaces start with no tasks or categories. To try the starter records, set `APP_SEED_DEMO_DATA=true` before the first launch.

Open `/register` to create an account or `/login` to sign in. Each account starts with an empty workspace. Focus stores its records in a dedicated PostgreSQL schema and its files under `APP_STORAGE_ROOT/workspaces/<account-id>/`. The database user needs permission to create schemas. On upgrade, existing single-workspace data stays in the original schema and storage directories. If you have a Focus backup of that workspace, you can restore it into the intended account from Settings.

PostgreSQL data persists under `postgres-data/` (separate from the `storage/` directory). The bundled server listens on local port `5436` by default and stops cleanly with the application. Flyway creates and validates the schema automatically.

To run the packaged application:

```bash
java -jar productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar
```

Use another local database port when `5436` is occupied:

```bash
EMBEDDED_POSTGRES_PORT=5544 java -jar productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar
```

## Production PostgreSQL

The bundled database is intended for the single-user local application. The `prod` profile disables it and requires an externally managed PostgreSQL database with explicit credentials:

```bash
SPRING_PROFILES_ACTIVE=prod \
DB_URL=jdbc:postgresql://database-host:5432/productivity_tracker \
DB_USERNAME=productivity \
DB_PASSWORD=replace_with_a_secret \
java -jar productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar
```

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| `SERVER_PORT` | `8484` | HTTP port |
| `APP_STORAGE_ROOT` | `./storage` | Attachments and exported files location |
| `APP_POSTGRES_DATA_DIR` | `./postgres-data` | Bundled PostgreSQL database directory |
| `APP_SEED_DEMO_DATA` | `false` | Seed optional starter records |
| `APP_EMBEDDED_POSTGRES_ENABLED` | `true` | Start bundled PostgreSQL; set to `false` for an external database |
| `EMBEDDED_POSTGRES_PORT` | `5436` | Bundled PostgreSQL local port |
| `DB_URL` | unset locally | External PostgreSQL JDBC URL; setting it bypasses bundled PostgreSQL |
| `DB_USERNAME` | `postgres` locally | External database username |
| `DB_PASSWORD` | empty locally | Database password |

## Architecture

The Maven reactor is a modular monolith. Category, task, progress, and attachment modules own persistence; board, overdue, history, and analytics derive their views from those records. `productivity-app` integrates the modules and owns the Thymeleaf web layer, static assets, configuration, and migrations.

## Native Installers & Executables

To install on macOS, open the Focus DMG in Finder, double-click
**Install Focus.app**, and follow the prompts. The installer places Focus in
**Applications**. Eject the disk image and launch Focus from
**Finder → Applications → Focus**.

Build the local distributions from source. On macOS, the packaging script generates the DMG, portable ZIP, and standalone JAR under [`bin/`](bin/).

```bash
./packaging/package-macos.sh
```

To build just the standalone JAR on macOS or Linux:

```bash
mvn package
cp productivity-app/target/productivity-app-1.0.0-SNAPSHOT.jar bin/focus.jar
```

```bash
# macOS and Linux CLI & service controllers:
./bin/mac/focus {run|start|stop|restart|status|logs|update|uninstall}
./bin/linux/focus {run|start|stop|restart|status|logs|update|uninstall}

# Linux user service (systemd, from the repository root):
./focus.sh {install|start|stop|refresh|status|logs|update|uninstall}
./focus.sh modules {list|hide <module>|show <module>}

# Windows Service (Command Prompt or PowerShell):
.\bin\windows\focus.bat {install|start|stop|refresh|status|backup|unregister|uninstall}
.\bin\windows\focus.bat modules {list|hide <module>|show <module>}

# Standalone Updaters:
./bin/mac/update
./bin/linux/update
.\bin\windows\focus.bat update

# Standalone Uninstallers (from the repository root):
./uninstall.sh           # macOS or Linux, prompts before removal
.\focus.bat uninstall          # Windows, removes Focus and its database, keeps attachments
.\focus.bat uninstall -all     # Windows, also removes local attachments and exports
./bin/mac/uninstall
./bin/linux/uninstall
```

See the [command reference](bin/README.md) and the [Windows setup guide](bin/windows/README.md).

## Tests

```bash
mvn test
```

The application integration tests start the full Spring context against an in-memory H2 database, run Flyway, render primary routes, validate task input, verify the task completion lifecycle, and check CSV export.

## License

Focus is available under the [MIT License](LICENSE). Third-party components
retain their own licenses.
