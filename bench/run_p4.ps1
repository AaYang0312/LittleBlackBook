$ErrorActionPreference = "Continue"
for ($i = 0; $i -lt 30; $i++) {
    try {
        $r = Invoke-WebRequest -UseBasicParsing http://localhost:8080/healthz -TimeoutSec 2
        if ($r.StatusCode -eq 200) { break }
    } catch {}
    Start-Sleep 1
}
function Metrics9100 { (Invoke-WebRequest -UseBasicParsing http://localhost:9100/metrics).Content -split "`n" | Select-String "^xbs_(cache_hits_total|bloom_intercepted_total)" }
function ComSelect { [int64]((docker exec deployments-mysql-1 mysql -uroot -proot123 -N -e "SHOW GLOBAL STATUS LIKE 'Com_select'" 2>$null) -replace '.*\s', '') }

"=== 1. detail-hot ==="
$s0 = ComSelect
.\bin\bench.exe -scenario detail -c 200 -d 20s -out docs/benchmark/results-p4.jsonl
$s1 = ComSelect
"MySQL Com_select delta during detail-hot = $($s1 - $s0)"
Metrics9100

"=== 2. notfound (penetration attack) ==="
$s0 = ComSelect
.\bin\bench.exe -scenario notfound -c 200 -d 20s -out docs/benchmark/results-p4.jsonl
$s1 = ComSelect
"MySQL Com_select delta during notfound = $($s1 - $s0)"
Metrics9100
