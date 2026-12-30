# What the PC was doing while the tests ran: every 10 s the processor's clock (% of its base clock; under 100 on a long run is the
# machine, not the tests), its load, free RAM, Defender's processor time (% of one core) and the load of
# threads 0 to 7 and 8 to 11 apart (on this PC the fast and the slow cores: only the second busy = the build is not on the fast ones), as CSV. Started and stopped by
# app/build.gradle.kts, which keeps the file beside a full run's times (app/build/test-times/<when>/load.csv).
# It ends by itself when the process that started it is gone, or after two hours.
param([Parameter(Mandatory)][string]$Out, [Parameter(Mandatory)][int]$Parent, [int]$Every = 10)
$paths = '\Processor Information(_Total)\% Processor Performance', '\Processor Information(_Total)\% Processor Time',
    '\Memory\Available MBytes', '\Process(MsMpEng)\% Processor Time'
'time,clock_pct,cpu_pct,free_mb,defender_pct,threads_0_7_pct,threads_8_11_pct' | Out-File -FilePath $Out -Encoding ascii
$end = (Get-Date).AddHours(2)
while ((Get-Date) -lt $end -and (Get-Process -Id $Parent -ErrorAction SilentlyContinue)) {
    $s = @((Get-Counter -Counter ($paths + '\Processor Information(*)\% Processor Time') -ErrorAction SilentlyContinue).CounterSamples)
    $row = foreach ($p in $paths) {
        $v = $s | Where-Object { $_.Path.EndsWith($p, [StringComparison]::OrdinalIgnoreCase) } | Select-Object -First 1
        if ($v) { [int]$v.CookedValue } else { '' }
    }
    $row = @($row) + $(foreach ($r in (0, 7), (8, 11)) {
        $t = @($s | Where-Object { $_.Path -match 'information\(0,(\d+)\)\\% processor time$' -and [int]$Matches[1] -ge $r[0] -and [int]$Matches[1] -le $r[1] })
        if ($t) { [int]($t | Measure-Object -Property CookedValue -Average).Average } else { '' }
    })
    ((Get-Date -Format 'HH:mm:ss'), ($row -join ',')) -join ',' | Out-File -FilePath $Out -Encoding ascii -Append
    Start-Sleep -Seconds ([Math]::Max(1, $Every - 1))
}
