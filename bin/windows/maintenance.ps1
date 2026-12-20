function Start-FocusMaintenance([int]$Port, [string]$StaticRoot = (Join-Path $script:RepoRoot 'productivity-app\src\main\resources\static')) {
    $maintenancePage = Join-Path $staticRoot 'maintenance.html'
    if (-not (Test-Path -LiteralPath $maintenancePage -PathType Leaf)) {
        throw "Could not find the maintenance page at $maintenancePage."
    }

    $stageFile = [IO.Path]::GetTempFileName()
    $job = Start-Job -ArgumentList $Port, $staticRoot, $maintenancePage, $stageFile -ScriptBlock {
        param([int]$Port, [string]$StaticRoot, [string]$MaintenancePage, [string]$StageFile)
        $ErrorActionPreference = 'Stop'
        $listener = New-Object System.Net.HttpListener
        $listener.Prefixes.Add("http://+:$Port/")
        $staticRoot = [IO.Path]::GetFullPath($StaticRoot)
        $staticRootPrefix = $staticRoot.TrimEnd([IO.Path]::DirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar
        $themeScript = [IO.Path]::GetFullPath((Join-Path $staticRoot '..\..\..\..\..\productivity-framework\src\main\resources\static\js\focus-theme.js'))
        $pageTemplate = [IO.File]::ReadAllText($MaintenancePage)
        try {
            $listener.Start()
            $returnAt = [DateTimeOffset]::Now.AddMinutes(5)
            $culture = [Globalization.CultureInfo]::InvariantCulture
            $returnTimestamp = $returnAt.ToUniversalTime().ToString("yyyy-MM-dd'T'HH:mm:ss'Z'", $culture)
            $returnClock = $returnAt.ToString('h:mm tt', $culture)
            $pageBody = [Text.Encoding]::UTF8.GetBytes($pageTemplate.Replace(
                '<time id="return-time" datetime="" hidden></time>',
                ('<time id="return-time" datetime="{0}">{1}</time>' -f $returnTimestamp, $returnClock)))
            Write-Output 'Listening'
            while ($listener.IsListening) {
                $pending = $listener.BeginGetContext($null, $null)
                while (-not $pending.AsyncWaitHandle.WaitOne(200)) {}
                $context = $listener.EndGetContext($pending)
                $response = $context.Response
                try {
                    $response.StatusCode = 503
                    $response.Headers['Retry-After'] = '5'
                    $response.Headers['X-Focus-Maintenance'] = '1'
                    $stage = '0'
                    try {
                        $value = [IO.File]::ReadAllText($StageFile).Trim()
                        if ($value -match '^[0-4]$') { $stage = $value }
                    } catch [IO.IOException] {}
                    $response.Headers['X-Focus-Maintenance-Stage'] = $stage
                    $response.Headers['Cache-Control'] = 'no-store'
                    $body = $pageBody
                    $contentType = 'text/html; charset=utf-8'
                    $relativePath = [Uri]::UnescapeDataString($context.Request.Url.AbsolutePath.TrimStart('/'))
                    if ($relativePath -eq 'js/focus-theme.js' -and [IO.File]::Exists($themeScript)) {
                        $response.StatusCode = 200
                        $body = [IO.File]::ReadAllBytes($themeScript)
                        $contentType = 'text/javascript; charset=utf-8'
                    } elseif ($relativePath -and $relativePath -ne 'maintenance.html') {
                        $assetPath = [IO.Path]::GetFullPath((Join-Path $staticRoot $relativePath))
                        if ($assetPath.StartsWith($staticRootPrefix, [StringComparison]::OrdinalIgnoreCase) -and
                            [IO.File]::Exists($assetPath)) {
                            $response.StatusCode = 200
                            $body = [IO.File]::ReadAllBytes($assetPath)
                            $contentType = switch ([IO.Path]::GetExtension($assetPath).ToLowerInvariant()) {
                                '.css' { 'text/css; charset=utf-8' }
                                '.html' { 'text/html; charset=utf-8' }
                                '.js' { 'text/javascript; charset=utf-8' }
                                '.svg' { 'image/svg+xml' }
                                '.png' { 'image/png' }
                                '.jpg' { 'image/jpeg' }
                                '.jpeg' { 'image/jpeg' }
                                '.webp' { 'image/webp' }
                                '.woff2' { 'font/woff2' }
                                default { 'application/octet-stream' }
                            }
                        }
                    }
                    $response.ContentType = $contentType
                    $response.ContentLength64 = $body.Length
                    if ($context.Request.HttpMethod -ne 'HEAD') {
                        $response.OutputStream.Write($body, 0, $body.Length)
                    }
                } catch [System.Net.HttpListenerException], [System.IO.IOException] {
                    # The browser may disconnect while refreshing.
                } finally {
                    $response.Close()
                }
            }
        } catch {
            Write-Output "Error: $($_.Exception.Message)"
            throw
        } finally {
            $listener.Close()
        }
    }

    $job | Add-Member -NotePropertyName FocusStageFile -NotePropertyValue $stageFile
    try {
        $deadline = [DateTime]::UtcNow.AddSeconds(15)
        $jobOutput = @()
        while ([DateTime]::UtcNow -lt $deadline) {
            $jobOutput += @(Receive-Job -Job $job -ErrorAction SilentlyContinue)
            if ($jobOutput -contains 'Listening' -and $job.State -eq 'Running') {
                return $job
            }
            if ($job.State -in 'Failed', 'Stopped', 'Completed') { break }
            Start-Sleep -Milliseconds 200
        }
        $jobOutput += @(Receive-Job -Job $job -ErrorAction SilentlyContinue)
        $reason = ($jobOutput | Where-Object { $_ -like 'Error:*' } | Select-Object -First 1)
        if (-not $reason -and $job.ChildJobs.Count -gt 0 -and $job.ChildJobs[0].JobStateInfo.Reason) {
            $reason = $job.ChildJobs[0].JobStateInfo.Reason.Message
        }
        if ($reason) {
            throw "Could not serve the maintenance page on port ${Port}: $reason"
        }
        throw "Could not serve the maintenance page on port $Port."
    } catch {
        Stop-FocusMaintenance $job
        throw
    }
}

function Set-FocusMaintenanceStage($Job, [int]$Stage) {
    try {
        [IO.File]::WriteAllText($Job.FocusStageFile, [string]$Stage)
    } catch [IO.IOException] {
        Write-Verbose 'Could not update the maintenance notice.'
    }
}

function Stop-FocusMaintenance($Job) {
    if ($null -eq $Job) { return }
    Stop-Job -Job $Job -ErrorAction SilentlyContinue
    Remove-Job -Job $Job -Force -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $Job.FocusStageFile -Force -ErrorAction SilentlyContinue
}
