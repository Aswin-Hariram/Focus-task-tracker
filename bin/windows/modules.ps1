param(
    [ValidateSet('modules')]
    [string]$Command,
    [ValidateSet('list', 'hide', 'show', 'help')]
    [string]$Action = 'list',
    [ValidateSet('board', 'starred', 'overdue', 'history', 'analytics', 'all')]
    [string]$Module
)

$ErrorActionPreference = 'Stop'
$statePath = Join-Path $PSScriptRoot 'focus-modules.properties'
$modules = 'board', 'starred', 'overdue', 'history', 'analytics'

try {
    if ($Action -eq 'help') {
        Write-Output 'Usage: focus.bat modules [list | hide <module|all> | show <module|all>]'
        Write-Output "Modules: $($modules -join ', ')"
        exit 0
    }

    if ($Action -in 'hide', 'show') {
        if (-not $Module) { throw 'Specify a module name or all. Run focus.bat modules help for the list.' }
        # Serialize updates so two callers cannot overwrite each other's changes.
        $lock = [IO.File]::Open("$statePath.lock", 'OpenOrCreate', 'ReadWrite', 'None')
    }

    try {
        $state = @{}
        foreach ($name in $modules) { $state[$name] = $true }
        if (Test-Path -LiteralPath $statePath) {
            foreach ($line in Get-Content -LiteralPath $statePath) {
                if ($line -match '^focus\.modules\.([a-z]+)=(true|false)$' -and $state.ContainsKey($Matches[1])) {
                    $state[$Matches[1]] = $Matches[2] -eq 'true'
                }
            }
        }

        if ($Action -eq 'list') {
            foreach ($name in $modules) {
                $visibility = if ($state[$name]) { 'shown' } else { 'hidden' }
                Write-Output "${name}: $visibility"
            }
            exit 0
        }

        $selected = if ($Module -eq 'all') { $modules } else { $Module }
        foreach ($name in $selected) { $state[$name] = $Action -eq 'show' }
        $lines = foreach ($name in $modules) {
            "focus.modules.$name=$($state[$name].ToString().ToLowerInvariant())"
        }
        $temporaryPath = "$statePath.$PID.tmp"
        try {
            [IO.File]::WriteAllLines($temporaryPath, [string[]]$lines)
            if ([IO.File]::Exists($statePath)) {
                [IO.File]::Replace($temporaryPath, $statePath, [NullString]::Value)
            } else {
                [IO.File]::Move($temporaryPath, $statePath)
            }
        } finally {
            if ([IO.File]::Exists($temporaryPath)) { [IO.File]::Delete($temporaryPath) }
        }
        Write-Output 'Module settings saved. Run focus.bat refresh to apply them to the installed service.'
    } finally {
        if ($lock) { $lock.Dispose() }
    }
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
}
