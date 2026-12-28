<#
.SYNOPSIS
    ReadTrace cloud backend smoke verification script (zero secrets, placeholder params).

.DESCRIPTION
    Verifies within ~10s against a warm deployment:
      1. GET /health and GET /health/ready (real DB probe + dbLatencyMs)
      2. OPTIONS /sync/push CORS preflight for AllowedOrigin
      3. Unauthenticated 401 guard across V1-V4 / AI proxy protected endpoints
      4. Public share negative probe GET /s/smoke-nonexistent-token -> 404 (verifies V3 share_links query)
      5. Optional authenticated read-only checks (when -BearerToken is passed; token is never printed):
         - GET /auth/me (V1), GET /sync/stats, GET /sync/snapshots (V2),
           GET /share/links (V3), GET /auth/avatar (V4), GET /ai/status
      6. Optional avatar round-trip (ONLY with -BearerToken AND -TestAvatarRoundTrip):
         PUT 1x1 PNG -> GET 200 -> DELETE (CAUTION: replaces & removes existing avatar!)

    Note: To confirm the schema_migrations V1-V5 ledger directly without DB credentials,
    inspect Render startup logs for "Applied schema migration V1/V2/V3/V4/V5" (or idempotent skip).

.EXAMPLE
    pwsh -File tools/smoke_cloud.ps1 -BaseUrl "https://YOUR_RENDER_HOST" -AllowedOrigin "https://YOUR_WEB_DOMAIN"

.EXAMPLE
    pwsh -File tools/smoke_cloud.ps1 -BaseUrl "https://YOUR_RENDER_HOST" -AllowedOrigin "https://YOUR_WEB_DOMAIN" -TimeoutSec 60
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = "https://YOUR_RENDER_HOST",
    [string]$AllowedOrigin = "https://YOUR_WEB_DOMAIN",
    [string]$BearerToken = "",
    [switch]$TestAvatarRoundTrip,
    [int]$TimeoutSec = 15
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$trimmedBase = $BaseUrl.Trim().TrimEnd("/")
if ([string]::IsNullOrWhiteSpace($trimmedBase) -or $trimmedBase -match "YOUR_RENDER_HOST") {
    Write-Host "[USAGE] Pass a real -BaseUrl, e.g.:" -ForegroundColor Yellow
    Write-Host "  pwsh -File tools/smoke_cloud.ps1 -BaseUrl https://YOUR_RENDER_HOST -AllowedOrigin https://YOUR_WEB_DOMAIN"
    Write-Host "  (Placeholder URL detected; no network requests were sent.)"
    exit 2
}

$script:PassCount = 0
$script:FailCount = 0
$script:WarnCount = 0
$script:UseBasicParsing = ($PSVersionTable.PSVersion.Major -lt 6)

function Invoke-SmokeRequest {
    param(
        [Parameter(Mandatory = $true)][string]$Method,
        [Parameter(Mandatory = $true)][string]$Url,
        [hashtable]$Headers = @{},
        [byte[]]$BodyBytes = $null,
        [string]$ContentType = ""
    )

    $params = @{
        Method             = $Method
        Uri                = $Url
        Headers            = $Headers
        TimeoutSec         = $TimeoutSec
        MaximumRedirection = 0
        ErrorAction        = "Stop"
    }
    if ($script:UseBasicParsing) {
        $params["UseBasicParsing"] = $true
    }
    if ($null -ne $BodyBytes) {
        $params["Body"] = $BodyBytes
    }
    if (-not [string]::IsNullOrWhiteSpace($ContentType)) {
        $params["ContentType"] = $ContentType
    }

    try {
        $resp = Invoke-WebRequest @params
        return [pscustomobject]@{
            StatusCode = [int]$resp.StatusCode
            Headers    = $resp.Headers
            Content    = [string]$resp.Content
            Error      = ""
        }
    } catch {
        $ex = $_.Exception
        $exResp = if ($null -ne $ex -and $ex.PSObject.Properties["Response"]) { $ex.Response } else { $null }
        if ($null -ne $exResp) {
            $status = 0
            try { $status = [int]$exResp.StatusCode } catch { $status = 0 }
            $respHeaders = @{}
            try {
                if ($exResp.Headers.PSObject.Properties["AllKeys"]) {
                    foreach ($k in $exResp.Headers.AllKeys) {
                        $respHeaders[$k] = $exResp.Headers[$k]
                    }
                } else {
                    foreach ($h in $exResp.Headers) {
                        $respHeaders[$h.Key] = ($h.Value -join ", ")
                    }
                }
            } catch {}
            $bodyText = ""
            $errDetails = if ($_.PSObject.Properties["ErrorDetails"]) { $_.ErrorDetails } else { $null }
            if ($null -ne $errDetails -and $errDetails.PSObject.Properties["Message"] -and $errDetails.Message) {
                $bodyText = [string]$errDetails.Message
            }
            return [pscustomobject]@{
                StatusCode = $status
                Headers    = $respHeaders
                Content    = $bodyText
                Error      = ""
            }
        }
        $errMsg = if ($null -ne $ex -and $ex.Message) { [string]$ex.Message } else { [string]$_ }
        return [pscustomobject]@{
            StatusCode = 0
            Headers    = @{}
            Content    = ""
            Error      = $errMsg
        }
    }
}

function Get-HeaderValue {
    param($Headers, [string]$Name)
    if ($null -eq $Headers) { return "" }
    foreach ($k in $Headers.Keys) {
        if ($k.ToString().Equals($Name, [StringComparison]::OrdinalIgnoreCase)) {
            $v = $Headers[$k]
            if ($v -is [array]) { return ($v -join ", ") }
            return [string]$v
        }
    }
    return ""
}

function Report-Result {
    param(
        [string]$Level,
        [string]$Name,
        [string]$Detail
    )
    switch ($Level) {
        "PASS" {
            $script:PassCount++
            Write-Host "[PASS] $Name -- $Detail" -ForegroundColor Green
        }
        "WARN" {
            $script:WarnCount++
            Write-Host "[WARN] $Name -- $Detail" -ForegroundColor Yellow
        }
        default {
            $script:FailCount++
            Write-Host "[FAIL] $Name -- $Detail" -ForegroundColor Red
        }
    }
}

$sw = [System.Diagnostics.Stopwatch]::StartNew()
Write-Host "=== ReadTrace Cloud Smoke Check ===" -ForegroundColor Cyan
Write-Host "Target: $trimmedBase (timeout=${TimeoutSec}s)"

# 1. Liveness & readiness (DB probe)
$rHealth = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/health"
if ($rHealth.StatusCode -eq 200) {
    try {
        $j = $rHealth.Content | ConvertFrom-Json
        if ($j.status -eq "ok" -and $j.service -eq "readtrace-sync-server") {
            Report-Result "PASS" "GET /health" "status=ok service=$($j.service)"
        } else {
            Report-Result "FAIL" "GET /health" "unexpected payload: $($rHealth.Content)"
        }
    } catch {
        Report-Result "FAIL" "GET /health" "invalid JSON: $($rHealth.Content)"
    }
} else {
    Report-Result "FAIL" "GET /health" "HTTP $($rHealth.StatusCode) $($rHealth.Error)"
}

$rReady = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/health/ready"
if ($rReady.StatusCode -eq 200) {
    try {
        $j = $rReady.Content | ConvertFrom-Json
        if ($j.status -eq "ok" -and $j.db -eq "ok") {
            Report-Result "PASS" "GET /health/ready" "db=ok dbLatencyMs=$($j.dbLatencyMs)"
        } else {
            Report-Result "FAIL" "GET /health/ready" "payload=$($rReady.Content)"
        }
    } catch {
        Report-Result "FAIL" "GET /health/ready" "invalid JSON: $($rReady.Content)"
    }
} else {
    Report-Result "FAIL" "GET /health/ready" "HTTP $($rReady.StatusCode) $($rReady.Error) $($rReady.Content)"
}

# 2. CORS preflight check
if ($AllowedOrigin -match "YOUR_WEB_DOMAIN") {
    Report-Result "WARN" "OPTIONS /sync/push (CORS)" "placeholder AllowedOrigin; pass -AllowedOrigin https://YOUR_WEB_DOMAIN to verify exact origin"
} else {
    $corsHeaders = @{
        "Origin"                        = $AllowedOrigin.Trim().TrimEnd("/")
        "Access-Control-Request-Method" = "POST"
        "Access-Control-Request-Headers" = "Authorization, Content-Type"
    }
    $rCors = Invoke-SmokeRequest -Method "OPTIONS" -Url "$trimmedBase/sync/push" -Headers $corsHeaders
    $acao = Get-HeaderValue -Headers $rCors.Headers -Name "Access-Control-Allow-Origin"
    if (($rCors.StatusCode -eq 200 -or $rCors.StatusCode -eq 204) -and $acao -eq $corsHeaders["Origin"]) {
        Report-Result "PASS" "OPTIONS /sync/push (CORS)" "HTTP $($rCors.StatusCode) ACAO=$acao"
    } else {
        Report-Result "FAIL" "OPTIONS /sync/push (CORS)" "HTTP $($rCors.StatusCode) ACAO='$acao' expected='$($corsHeaders['Origin'])' $($rCors.Error)"
    }
}

# 3. Unauthenticated 401 guard checks (covers V1-V4 + sync + AI proxy)
$protectedRoutes = @(
    @{ Path = "/auth/me";                  Tag = "V1 auth" },
    @{ Path = "/sync/stats";               Tag = "sync stats" },
    @{ Path = "/sync/pull?cursor=0&limit=1"; Tag = "sync pull" },
    @{ Path = "/sync/snapshots";           Tag = "V2 sync_snapshots" },
    @{ Path = "/share/links";              Tag = "V3 share_links" },
    @{ Path = "/auth/avatar";              Tag = "V4 user_avatars" },
    @{ Path = "/sync/covers/smoke-check";  Tag = "V5 user_book_covers" },
    @{ Path = "/ai/status";                Tag = "AI proxy" }
)
foreach ($rt in $protectedRoutes) {
    $r = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase$($rt.Path)"
    if ($r.StatusCode -eq 401) {
        Report-Result "PASS" "401 Guard $($rt.Path)" "HTTP 401 ($($rt.Tag))"
    } else {
        Report-Result "FAIL" "401 Guard $($rt.Path)" "expected HTTP 401, got HTTP $($r.StatusCode) ($($rt.Tag)) $($r.Error)"
    }
}

# 4. Public share negative probe (executes SELECT on V3 share_links without auth)
$rShareProbe = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/s/smoke-nonexistent-token"
if ($rShareProbe.StatusCode -eq 404) {
    Report-Result "PASS" "GET /s/{nonexistent}" "HTTP 404 (V3 share_links query OK)"
} else {
    Report-Result "FAIL" "GET /s/{nonexistent}" "expected HTTP 404, got HTTP $($rShareProbe.StatusCode) $($rShareProbe.Error)"
}

# 5. Optional authenticated read-only checks (never echoes token)
if (-not [string]::IsNullOrWhiteSpace($BearerToken)) {
    $authHeaders = @{ "Authorization" = "Bearer $BearerToken" }

    $rMe = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/auth/me" -Headers $authHeaders
    if ($rMe.StatusCode -eq 200) {
        Report-Result "PASS" "Auth GET /auth/me" "HTTP 200 (V1 users/profile OK)"
    } else {
        Report-Result "FAIL" "Auth GET /auth/me" "HTTP $($rMe.StatusCode) $($rMe.Error)"
    }

    $rStats = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/sync/stats" -Headers $authHeaders
    if ($rStats.StatusCode -eq 200) {
        try {
            $sj = $rStats.Content | ConvertFrom-Json
            Report-Result "PASS" "Auth GET /sync/stats" "cursor=$($sj.cursor) total=$($sj.totalRecords)"
        } catch {
            Report-Result "PASS" "Auth GET /sync/stats" "HTTP 200"
        }
    } else {
        Report-Result "FAIL" "Auth GET /sync/stats" "HTTP $($rStats.StatusCode) $($rStats.Error)"
    }

    $rSnaps = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/sync/snapshots" -Headers $authHeaders
    if ($rSnaps.StatusCode -eq 200) {
        try {
            $sn = $rSnaps.Content | ConvertFrom-Json
            $count = if ($null -ne $sn.snapshots) { @($sn.snapshots).Count } else { 0 }
            Report-Result "PASS" "Auth GET /sync/snapshots" "HTTP 200 count=$count (V2 OK)"
        } catch {
            Report-Result "PASS" "Auth GET /sync/snapshots" "HTTP 200 (V2 OK)"
        }
    } else {
        Report-Result "FAIL" "Auth GET /sync/snapshots" "HTTP $($rSnaps.StatusCode) $($rSnaps.Error)"
    }

    $rLinks = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/share/links" -Headers $authHeaders
    if ($rLinks.StatusCode -eq 200) {
        try {
            $lk = $rLinks.Content | ConvertFrom-Json
            $count = if ($null -ne $lk.links) { @($lk.links).Count } else { 0 }
            Report-Result "PASS" "Auth GET /share/links" "HTTP 200 count=$count (V3 OK)"
        } catch {
            Report-Result "PASS" "Auth GET /share/links" "HTTP 200 (V3 OK)"
        }
    } else {
        Report-Result "FAIL" "Auth GET /share/links" "HTTP $($rLinks.StatusCode) $($rLinks.Error)"
    }

    $rAv = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/auth/avatar" -Headers $authHeaders
    if ($rAv.StatusCode -eq 200 -or $rAv.StatusCode -eq 404) {
        Report-Result "PASS" "Auth GET /auth/avatar" "HTTP $($rAv.StatusCode) (V4 user_avatars OK)"
    } else {
        Report-Result "FAIL" "Auth GET /auth/avatar" "HTTP $($rAv.StatusCode) $($rAv.Error)"
    }

    $rAi = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/ai/status" -Headers $authHeaders
    if ($rAi.StatusCode -eq 200) {
        try {
            $aj = $rAi.Content | ConvertFrom-Json
            Report-Result "PASS" "Auth GET /ai/status" "enabled=$($aj.enabled) configured=$($aj.configured) limit=$($aj.hourlyLimit)"
        } catch {
            Report-Result "PASS" "Auth GET /ai/status" "HTTP 200"
        }
    } else {
        Report-Result "FAIL" "Auth GET /ai/status" "HTTP $($rAi.StatusCode) $($rAi.Error)"
    }

    # 6. Optional destructive avatar round-trip (only when explicitly requested)
    if ($TestAvatarRoundTrip) {
        Write-Host "[INFO] Running -TestAvatarRoundTrip (1x1 PNG PUT -> GET -> DELETE)..." -ForegroundColor Yellow
        $png1x1 = [Convert]::FromBase64String("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")
        $rPut = Invoke-SmokeRequest -Method "PUT" -Url "$trimmedBase/auth/avatar" -Headers $authHeaders -BodyBytes $png1x1 -ContentType "image/png"
        if ($rPut.StatusCode -eq 200) {
            $rGetAv = Invoke-SmokeRequest -Method "GET" -Url "$trimmedBase/auth/avatar" -Headers $authHeaders
            $ct = Get-HeaderValue -Headers $rGetAv.Headers -Name "Content-Type"
            if ($rGetAv.StatusCode -eq 200 -and $ct -like "image/png*") {
                Report-Result "PASS" "Avatar round-trip PUT+GET" "HTTP 200 Content-Type=$ct"
            } else {
                Report-Result "FAIL" "Avatar round-trip GET" "HTTP $($rGetAv.StatusCode) Content-Type='$ct'"
            }
            $rDelAv = Invoke-SmokeRequest -Method "DELETE" -Url "$trimmedBase/auth/avatar" -Headers $authHeaders
            if ($rDelAv.StatusCode -eq 200) {
                Report-Result "PASS" "Avatar round-trip DELETE" "HTTP 200 (restored)"
            } else {
                Report-Result "FAIL" "Avatar round-trip DELETE" "HTTP $($rDelAv.StatusCode) $($rDelAv.Error)"
            }
        } else {
            Report-Result "FAIL" "Avatar round-trip PUT" "HTTP $($rPut.StatusCode) $($rPut.Error)"
        }
    }
} else {
    Write-Host "[INFO] Skipped authenticated V1-V5 checks (pass -BearerToken <token> to enable)." -ForegroundColor DarkGray
}

$sw.Stop()
$elapsed = [Math]::Round($sw.Elapsed.TotalSeconds, 2)
Write-Host ("--- Summary: {0} passed, {1} warned, {2} failed in {3}s ---" -f $script:PassCount, $script:WarnCount, $script:FailCount, $elapsed)
Write-Host "[NOTE] Full schema_migrations ledger (V1-V5) confirmation: check Render startup logs for 'Applied schema migration V1/V2/V3/V4/V5'." -ForegroundColor DarkGray

if ($script:FailCount -gt 0) {
    exit 1
}
exit 0
