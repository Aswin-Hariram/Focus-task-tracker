# Windows batch command reference

Run these commands from `bin\windows` in Command Prompt. In PowerShell, prefix
each batch filename with `.\`. For a new installation, follow the
[GitHub clone and service setup guide](README.md) first.

## focus.bat

`focus.bat` runs `focus.ps1` to manage the `FocusTracker` Windows service.
Service changes request administrator elevation. `status` and `help` can run
without elevation.

| Command | What it does |
| --- | --- |
| `focus.bat start` | Builds a fresh Windows JAR, stops and unregisters the old service, then registers and starts its replacement with bundled PostgreSQL. Double-clicking runs this command. |
| `focus.bat stop` | Stops the service while keeping it registered for automatic startup. |
| `focus.bat refresh` | Stops and starts the installed service to reload the existing JAR and saved module settings. `restart` is an alias. |
| `focus.bat status` | Reports the current service state or whether it is uninstalled. |
| `focus.bat install` | Installs and starts the service if needed, building the JAR when it is missing. |
| `focus.bat backup` | Saves the bundled database, local storage, matching JAR, and Windows configuration together. |
| `focus.bat unregister` | Stops Focus and its bundled PostgreSQL instance and removes the Windows service registration. Keeps the installation files and data. |
| `focus.bat uninstall` | Unregisters Focus and deletes the installed JARs, WinSW, bundled PostgreSQL data, and database snapshots. Keeps local attachment files. |
| `focus.bat uninstall -all` | Also deletes the checkout's local storage directory, including attachments and exports stored there. |
| `focus.bat update` | Builds the Git source, then serves a maintenance page while it installs the JAR and restarts the Windows service. |
| `focus.bat help` | Prints the available commands. |

After pulling changes, run `focus.bat start` to rebuild and replace the service.
Unregister the service before moving the checkout to a different path.
Uninstall also works after unregistering. Workspace copies outside the
checkout stay in their folders.

## focus.bat backup

The command briefly stops Focus and its bundled PostgreSQL database. It saves
a dated copy under `Documents\focus\Backups\Windows Service` and restarts Focus if it was running.
Existing snapshots under `bin\windows\backups` stay there. Browser downloads from the Focus
Settings page also keep an account ZIP under `Documents\focus\Backups` when made locally.
The backup contains the checkout's local attachments and exports. External
databases and workspace copies outside the checkout are outside its scope.
Standalone backups survive `focus.bat uninstall -all`.

## focus.bat update

`focus.bat update` also works from the checkout root. It fetches the Git source
and builds the Windows JAR while Focus is running. After validation, it stops
Focus and serves an HTTP 503 maintenance page during installation. `/maintenance` serves the latest page and
its assets from the fetched source. It backs up the installed JAR, replaces it
atomically, and restarts the existing `FocusTracker` service. The checkout's
`origin` is used unless overridden. Updates use the last branch installed from
that remote when it is recorded, or the remote’s default branch on first run.

| Command | What it does |
| --- | --- |
| `focus.bat update --branch <name>` | Builds from the named source branch. |
| `focus.bat update --repo <url>` | Builds from another Git repository. |
| `focus.bat update --no-restart` | Installs the JAR and saves a rollback snapshot. Use `focus.bat refresh` to start it later and `focus.bat update rollback` if startup fails. |
| `focus.bat update rollback` | Restores the previous JAR and the bundled PostgreSQL snapshot taken with it, then restarts the service. |
| `focus.bat update status` | Reports service and active/backup JAR status. |

Before replacing the JAR, the updater snapshots the stopped bundled PostgreSQL
cluster and the installed JAR in `productivity-app\postgres-data.backups`.
The new release starts with the existing database and can apply schema migrations.
If the build fails, the running service stays online. If
installation or startup fails after replacement, it first restores the saved
JAR and database. Attachments and configuration stay in their existing locations.

Manual rollback returns the live database to its pre-update state. The newer
database, including any writes after the update, is retained in a `displaced-*`
directory alongside the snapshots. This workflow covers the bundled PostgreSQL
cluster. External databases require a separate backup and recovery process.

## focus.bat modules

`focus.bat modules` saves optional module settings in
`bin\windows\focus-modules.properties`. Changes take effect the next time the
service starts. Hidden modules disappear from navigation and their routes are
disabled. Their data is preserved.

| Command | What it does |
| --- | --- |
| `focus.bat modules list` | Lists the saved visibility of each module. All are shown by default. |
| `focus.bat modules hide board` | Saves a setting to hide the Daily Board. |
| `focus.bat modules show board` | Saves a setting to show the Daily Board. |
| `focus.bat modules hide all` | Saves a setting to hide all five optional modules. |
| `focus.bat modules show all` | Saves a setting to show all five optional modules. |
| `focus.bat modules help` | Prints usage and the supported module names. |

The module names are `board`, `starred`, `overdue`, `history`, and
`analytics`. Build with all five modules packaged so each can be shown again.

For example, to hide the Daily Board and History while Focus is running:

```cmd
focus.bat modules hide board
focus.bat modules hide history
focus.bat modules list
focus.bat refresh
```

If the service is stopped, use `focus.bat start` to apply the saved settings and
bring Focus online.
