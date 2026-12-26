# Clone Focus from GitHub and run it as a Windows service

These steps use Command Prompt on 64-bit Windows. Focus runs as the
`FocusTracker` service under the built-in LocalService account and starts
automatically after Windows boots.

## 1. Install the prerequisites

Install a 64-bit Java 17 JDK and the
[Microsoft Visual C++ Redistributable (x64)](https://aka.ms/vc14/vc_redist.x64.exe)
required by bundled PostgreSQL. Set `JAVA_HOME` to the JDK directory.

If you already have the Focus source files, `focus.bat install` and
`focus.bat update` can install missing Git through Windows Package Manager
(App Installer) and missing Maven from Maven Central. They use the tools
in the same run. Internet access is required for downloads and builds.
To clone Focus from the command line, install Git before running the next step.

Focus uses the installing Windows user's Documents folder for its default workspace.
If you upgrade from a release whose updater predates Documents support, run
`focus.bat install` and then `focus.bat refresh` once from your normal Windows
session to configure Documents access and the File Explorer launcher. Focus moves workspaces from
the old LocalService default when they are next accessed and keeps explicitly selected
workspace folders. **Open in Explorer** requires that Windows user to be signed in.

The service cannot display a Windows permission prompt when you change the workspace
folder in Settings. To use a different local folder, run this from an elevated
Command Prompt in the Focus checkout, then retry saving the folder in Settings:

```cmd
bin\windows\focus.bat install -WorkspaceDocuments "C:\Users\your-name\Documents"
bin\windows\focus.bat refresh
```

The installer provisions the access that LocalService needs for the selected folder.

## 2. Clone the repository

Choose a local folder that the LocalService account can read. From that folder, run:

```cmd
git clone https://github.com/Aswin-Hariram/Focus-task-tracker.git
cd Focus-task-tracker
dir bin\windows\*.bat
```

The checkout should contain `bin\windows\focus.bat`. If it is missing,
check out the branch that contains the Windows service scripts before continuing.
If GitHub prompts for access, sign in with an account that can read the repository.

## 3. Start and verify the service

Stop any manually launched Focus instance or legacy Focus scheduled task before
starting the service. From the repository root, run:

```cmd
bin\windows\focus.bat start
bin\windows\focus.bat status
```

Accept the administrator prompt. Each start builds a fresh Windows JAR before
stopping the existing service, shuts down its bundled PostgreSQL, and replaces
the service registration. The replacement uses the same database and attachment
directories. The script downloads and verifies WinSW 2.12.0 if it is missing.
The status command should report
`FocusTracker: Running`. Open [Focus](http://localhost:8484) once the app has
started.

If installation, startup, or an update fails, check
`bin\windows\logs\error.log`. The file includes Maven output for failed builds.

If the service reports `Running` but the page does not load, check
`bin\windows\logs\focus.log` and `bin\windows\logs\FocusService.err.log`.
The default ports are `8484` for the app and `5436` for bundled PostgreSQL.
If the logs show an access error, check that LocalService can read the JDK,
JAR, wrapper, and configuration. The installer grants it modify access to
the logs, storage, and PostgreSQL data directories.

For everyday commands and module settings, see the
[Windows batch command reference](BATCH-COMMANDS.md). From the repository root,
run `focus update` to fetch and build the latest source while Focus runs. The
updater then serves a maintenance page at `/maintenance` while replacing the JAR
and restarting the existing Windows service. The registered FocusTracker service determines the installation
directory, so running the updater from another checkout still updates the
installed copy in place.

If an older checkout shows a plain maintenance page without the illustration or
estimated return time, update the Git checkout in the installed Focus directory
first (`git pull --ff-only` on its tracked branch). Then run `focus update` again.
The update command replaces the service JAR. Its PowerShell scripts still run
from the installed checkout, so those scripts need the Git pull to pick up
changes to the maintenance listener.
