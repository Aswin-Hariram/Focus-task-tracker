function Start-FocusMaintenance([int]$Port) {
    $job = Start-Job -ArgumentList $Port -ScriptBlock {
        param([int]$Port)
        $ErrorActionPreference = 'Stop'
        $listener = New-Object System.Net.HttpListener
        $listener.Prefixes.Add("http://+:$Port/")
        $body = [Text.Encoding]::UTF8.GetBytes(@'
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta http-equiv="refresh" content="20">
  <title>Focus is under maintenance</title>
  <style>
    body { font: 1rem system-ui, sans-serif; color: #17263c; background: #edf3fb; margin: 0; padding: 12vh 1.25rem; }
    main { max-width: 34rem; margin: auto; padding: 2rem; border-radius: 1rem; background: white; }
    h1 { margin-top: 0; }
  </style>
</head>
<body>
  <main>
    <h1>Focus is under maintenance</h1>
    <p>Focus is installing an update. This page refreshes every 20 seconds.</p>
  </main>
</body>
</html>
'@)
        try {
            $listener.Start()
            Write-Output 'Listening'
            while ($listener.IsListening) {
                $pending = $listener.BeginGetContext($null, $null)
                while (-not $pending.AsyncWaitHandle.WaitOne(200)) {}
                $context = $listener.EndGetContext($pending)
                $response = $context.Response
                try {
                    $response.StatusCode = 503
                    $response.ContentType = 'text/html; charset=utf-8'
                    $response.Headers['Retry-After'] = '20'
                    $response.Headers['Cache-Control'] = 'no-store'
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
        } finally {
            $listener.Close()
        }
    }

    try {
        $deadline = [DateTime]::UtcNow.AddSeconds(15)
        while ([DateTime]::UtcNow -lt $deadline) {
            if ((Receive-Job -Job $job) -contains 'Listening' -and $job.State -eq 'Running') {
                return $job
            }
            if ($job.State -in 'Failed', 'Stopped', 'Completed') { break }
            Start-Sleep -Milliseconds 200
        }
        throw "Could not serve the maintenance page on port $Port."
    } catch {
        Stop-FocusMaintenance $job
        throw
    }
}

function Stop-FocusMaintenance($Job) {
    if ($null -eq $Job) { return }
    Stop-Job -Job $Job -ErrorAction SilentlyContinue
    Remove-Job -Job $Job -Force -ErrorAction SilentlyContinue
}
