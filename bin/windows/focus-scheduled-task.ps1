param([ValidateSet('install', 'start', 'stop', 'status', 'uninstall')][string]$Action = 'status')
$ErrorActionPreference = 'Stop'
$taskName = 'Focus Productivity Tracker'
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
switch ($Action) {
    'install' {
        $java = (Get-Command javaw.exe).Source
        $jar = Join-Path $root 'bin\focus.jar'
        if (!(Test-Path -LiteralPath $jar)) { throw 'Build the app and copy its executable JAR to bin\focus.jar first.' }
        $workDir = Join-Path $root 'productivity-app'
        $logs = Join-Path $workDir 'target\service-logs'
        New-Item -ItemType Directory -Force -Path $logs | Out-Null
        $arguments = '-jar "{0}" "--logging.file.name={1}\focus.log"' -f $jar, $logs
        $user = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
        $taskAction = New-ScheduledTaskAction -Execute $java -Argument $arguments -WorkingDirectory $workDir
        $trigger = New-ScheduledTaskTrigger -AtLogOn -User $user
        $principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
        $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -MultipleInstances IgnoreNew
        Register-ScheduledTask -Force -TaskName $taskName -Action $taskAction -Trigger $trigger -Principal $principal -Settings $settings -Description 'Runs Focus silently at sign-in using the existing local database.' | Out-Null
        Start-ScheduledTask -TaskName $taskName
    }
    'start' { Start-ScheduledTask -TaskName $taskName }
    'stop' { Stop-ScheduledTask -TaskName $taskName }
    'status' { Get-ScheduledTask -TaskName $taskName | Select-Object TaskName, State; Get-ScheduledTaskInfo -TaskName $taskName }
    'uninstall' { Stop-ScheduledTask -TaskName $taskName; Unregister-ScheduledTask -TaskName $taskName -Confirm:$false }
}
