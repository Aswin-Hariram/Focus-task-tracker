# Focus Windows Service

Focus runs as the Windows service `FocusTracker` (display name: Focus Productivity Tracker), using WinSW 2.12.0 and the built-in LocalService account. It starts automatically after Windows boots, without signing in. The old scheduled task is disabled.

Run `focus.bat start`, `stop`, `restart`, `status`, or `uninstall` from this directory. Commands that modify the service request administrator elevation. Double-clicking focus.bat starts it. Uninstall removes the service, preserving application data.

Application: http://localhost:8484
Logs: `logs\focus.log`, `logs\FocusService.out.log`, `logs\FocusService.err.log`
Configuration: `FocusService.xml`
Data and attachments: `..\..\productivity-app\postgres-data` and `..\..\productivity-app\storage`

Do not move this installation while the service is installed. Stop and uninstall first, then run `focus.bat install` from the new location. The Java executable path is specified in FocusService.xml.

Wrapper source: https://github.com/winsw/winsw/releases/tag/v2.12.0
