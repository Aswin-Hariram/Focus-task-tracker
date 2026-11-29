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
| `focus.bat uninstall` | Stops the service and removes its registration. PostgreSQL data and attachments are preserved. |
| `focus.bat help` | Prints the available commands. |

After pulling changes, run `focus.bat start` to rebuild and replace the service.
Uninstall the service before moving the checkout to a different path.

## modules.bat

`modules.bat` runs `modules.ps1` to save optional module settings in
`bin\windows\focus-modules.properties`. Changes take effect the next time the
service starts. Hidden modules disappear from navigation and their routes are
disabled. Their data is preserved.

| Command | What it does |
| --- | --- |
| `modules.bat list` | Lists the saved visibility of each module. All are shown by default. Double-clicking lists the settings. |
| `modules.bat hide board` | Saves a setting to hide the Daily Board. |
| `modules.bat show board` | Saves a setting to show the Daily Board. |
| `modules.bat hide all` | Saves a setting to hide all five optional modules. |
| `modules.bat show all` | Saves a setting to show all five optional modules. |
| `modules.bat help` | Prints usage and the supported module names. |

The module names are `board`, `starred`, `overdue`, `history`, and
`analytics`. Build with all five modules packaged so each can be shown again.

For example, to hide the Daily Board and History while Focus is running:

```cmd
modules.bat hide board
modules.bat hide history
modules.bat list
focus.bat refresh
```

If the service is stopped, use `focus.bat start` to apply the saved settings and
bring Focus online.
