#requires -Version 7

# Asks Codex to review a pull request by posting an `@codex review` comment,
# optionally followed by extra instructions. Codex answers on the PR: findings
# arrive as a review with inline comments (the desktop app's Auto-fix delivers
# those to the session), a clean pass as a plain comment saying it found no
# major issues. Every request spends Codex usage, so this refuses drafts, a
# head Codex already reviewed, a request still in flight, and anything past the
# per-PR budget.
#
# -Status posts nothing and reports what Codex has said about the current head.
#
# Prints one JSON object. status is one of:
#   requested         the comment was posted and read back
#   pending           a request is still unanswered; nothing new sent
#   already-reviewed  Codex already reviewed this head; nothing sent
#   reviewed-clean    -Status: Codex found no major issues on this head
#   reviewed-findings -Status: Codex left a review with comments on this head
#   refused           -Status: Codex answered the last request without reviewing
#                     (no environment, usage limit); bot_reply says why. Such a
#                     request spends no budget, and a new one may be posted.
#   not-requested     -Status: no request covers this head yet
# bot_reply carries Codex's latest reply after the last request.
# Refusals and API failures throw instead.

[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateRange(1, [int]::MaxValue)]
    [int]$PullRequest,
    [ValidatePattern('^[^/]+/[^/]+$')]
    [string]$Repository,
    # Extra instructions appended after `@codex review`, e.g. what to focus on.
    # For prose with backticks or several lines, write a file and use
    # -InstructionsFile so the shell does not mangle it.
    [string]$Instructions,
    [string]$InstructionsFile,
    [switch]$Status,
    # Past the budget, a request in flight, or onto a reviewed head only when
    # dazewell asked for another Codex review by name.
    [switch]$Force
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$Utf8 = [System.Text.UTF8Encoding]::new($false)

$Budget = 2
$Trigger = '@codex review'
$BotLogin = 'chatgpt-codex-connector[bot]'
# A request Codex never answered stops counting as in flight after this, so one
# lost request cannot block the PR for good. It still counts against the budget.
$InFlightMinutes = 30

function Invoke-Gh {
    param([string[]]$Arguments)
    $Output = & gh @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "gh $($Arguments -join ' ') failed with exit code $LASTEXITCODE."
    }
    $Output
}

function Get-Pages {
    param([string]$Path)
    # --slurp wraps every page in one outer array; flatten it back out.
    $Pages = Invoke-Gh @('api', '--paginate', '--slurp', $Path) | ConvertFrom-Json -NoEnumerate
    @($Pages | ForEach-Object { $_ } | ForEach-Object { $_ })
}

function Test-Bot {
    param($User)
    $null -ne $User -and $User.login -eq $BotLogin
}

function Test-Request {
    param($Comment)
    # Anywhere in the comment: requests written by hand need not lead with it.
    -not (Test-Bot $Comment.user) -and $null -ne $Comment.body -and $Comment.body -match '(?i)@codex\s+review\b'
}

# Codex stamps what it reviewed as **Reviewed commit:** `<short sha>`.
function Get-ReviewedSha {
    param([string]$Body)
    if ($Body -match 'Reviewed commit:\*\*\s*`([0-9a-f]{7,40})`') { return $Matches[1] }
    $null
}

function Test-Head {
    param([string]$Sha)
    -not [string]::IsNullOrEmpty($Sha) -and $HeadSha.StartsWith($Sha, [StringComparison]::OrdinalIgnoreCase)
}

function Get-CodexState {
    $Comments = @(Get-Pages "repos/$Repository/issues/$PullRequest/comments")
    $Reviews = @(Get-Pages "repos/$Repository/pulls/$PullRequest/reviews" |
        Where-Object { Test-Bot $_.user } |
        Where-Object { $_.PSObject.Properties['submitted_at'] -and $_.submitted_at })
    $Requests = @($Comments | Where-Object { Test-Request $_ } | Sort-Object created_at)
    # The running summary Codex keeps edited on the PR is neither an answer nor a refusal.
    $Replies = @($Comments | Where-Object { (Test-Bot $_.user) -and $_.body -notmatch 'codex-pull-request-review-summary' } |
        Sort-Object created_at)

    $HeadReview = $Reviews | Where-Object { $_.commit_id -eq $HeadSha } |
        Sort-Object submitted_at | Select-Object -Last 1
    $HeadClean = $Replies | Where-Object {
        (Test-Head (Get-ReviewedSha $_.body)) -and $_.body -match "Didn't find any major issues"
    } | Select-Object -Last 1

    # What answered each request: the first bot event after it and before the
    # next one. A review or a receipt means Codex reviewed; any other reply
    # (no environment, usage limit) means it refused, which spends no budget.
    $Events = @(
        $Reviews | ForEach-Object { [pscustomobject]@{ At = [datetime]$_.submitted_at; Reviewed = $true } }
        $Replies | ForEach-Object { [pscustomobject]@{ At = [datetime]$_.created_at; Reviewed = $null -ne (Get-ReviewedSha $_.body) } }
    ) | Sort-Object At
    $Outcomes = for ($i = 0; $i -lt $Requests.Count; $i++) {
        $From = [datetime]$Requests[$i].created_at
        $To = if ($i + 1 -lt $Requests.Count) { [datetime]$Requests[$i + 1].created_at } else { [datetime]::MaxValue }
        $First = $Events | Where-Object { $_.At -gt $From -and $_.At -lt $To } | Select-Object -First 1
        if ($null -eq $First) { 'unanswered' } elseif ($First.Reviewed) { 'reviewed' } else { 'refused' }
    }
    $Outcomes = @($Outcomes)

    # A clean pass may be only a 👍 from Codex on the request, with no comment.
    # Read it for the last request; it covers the head if nothing was committed
    # after the request.
    $LastRequest = $Requests | Select-Object -Last 1
    if ($null -ne $LastRequest -and $Outcomes[-1] -eq 'unanswered') {
        $Thumbs = @(Get-Pages "repos/$Repository/issues/comments/$($LastRequest.id)/reactions" |
            Where-Object { (Test-Bot $_.user) -and $_.content -eq '+1' })
        if ($Thumbs.Count -gt 0) {
            $Outcomes[-1] = 'reviewed'
            $HeadDate = [datetime](Invoke-Gh @('api', "repos/$Repository/commits/$HeadSha", '--jq', '.commit.committer.date'))
            if ($null -eq $HeadClean -and $HeadDate -le [datetime]$LastRequest.created_at) { $HeadClean = $LastRequest }
        }
    }
    $Used = @($Outcomes | Where-Object { $_ -ne 'refused' }).Count
    $LastOutcome = $Outcomes | Select-Object -Last 1
    $InFlight = $LastOutcome -eq 'unanswered' -and
        ([datetime]$LastRequest.created_at).ToUniversalTime() -gt (Get-Date).ToUniversalTime().AddMinutes(-$InFlightMinutes)
    $BotReply = if ($null -ne $LastRequest) {
        $Replies | Where-Object { [datetime]$_.created_at -gt [datetime]$LastRequest.created_at } | Select-Object -Last 1
    }

    [pscustomobject]@{
        Requests   = $Requests
        Used       = $Used
        Refused    = $LastOutcome -eq 'refused'
        HeadReview = $HeadReview
        HeadClean  = $HeadClean
        InFlight   = $InFlight
        BotReply   = $BotReply
    }
}

function Write-Result {
    param([string]$State, [hashtable]$Extra = @{})
    $Result = [ordered]@{
        status         = $State
        repository     = $Repository
        pull_request   = $PullRequest
        head_sha       = $HeadSha
        requests_used  = $Codex.Used
        request_budget = $Budget
        bot_reply      = $null
    }
    if ($null -ne $Codex.BotReply) {
        $Body = $Codex.BotReply.body -replace '<!--.*?-->', '' -replace '(?s)<details>.*', ''
        $Result.bot_reply = [ordered]@{ url = $Codex.BotReply.html_url; excerpt = $Body.Trim() }
    }
    foreach ($Key in $Extra.Keys) { $Result[$Key] = $Extra[$Key] }
    [pscustomobject]$Result | ConvertTo-Json -Depth 6
}

if ([string]::IsNullOrWhiteSpace($Repository)) {
    # Resolve from origin: a bare `gh repo view` may pick a configured default on a fork.
    $Repository = (Invoke-Gh @('repo', 'view', (git remote get-url origin), '--json', 'nameWithOwner', '--jq', '.nameWithOwner')).Trim()
    if (-not $Repository) { throw 'Could not resolve the repository from origin.' }
}
if ($Instructions -and $InstructionsFile) { throw 'Pass -Instructions or -InstructionsFile, not both.' }
if ($InstructionsFile) { $Instructions = [System.IO.File]::ReadAllText((Resolve-Path -LiteralPath $InstructionsFile), $Utf8) }

$Pr = Invoke-Gh @('api', "repos/$Repository/pulls/$PullRequest") | ConvertFrom-Json
$HeadSha = $Pr.head.sha
$Codex = Get-CodexState

if ($Status) {
    if ($null -ne $Codex.HeadReview) {
        $Count = @(Get-Pages "repos/$Repository/pulls/$PullRequest/comments" |
            Where-Object { $_.pull_request_review_id -eq $Codex.HeadReview.id }).Count
        Write-Result 'reviewed-findings' @{ review_url = $Codex.HeadReview.html_url; comments = $Count }
    } elseif ($null -ne $Codex.HeadClean) {
        Write-Result 'reviewed-clean' @{ reply_url = $Codex.HeadClean.html_url }
    } elseif ($Codex.Refused) {
        Write-Result 'refused'
    } elseif ($Codex.InFlight) {
        Write-Result 'pending'
    } else {
        Write-Result 'not-requested'
    }
    return
}

if ($Pr.state -ne 'open') {
    throw "$Repository#$PullRequest is $($Pr.state); only an open pull request can be reviewed."
}
if ($Pr.draft) {
    throw "$Repository#$PullRequest is a draft. Mark it ready (gh pr ready $PullRequest) before requesting a review."
}
if (-not $Force -and ($null -ne $Codex.HeadReview -or $null -ne $Codex.HeadClean)) {
    Write-Result 'already-reviewed'
    return
}
if ($Codex.InFlight -and -not $Force) {
    Write-Result 'pending'
    return
}
if ($Codex.Used -ge $Budget -and -not $Force) {
    throw "$Repository#$PullRequest has used $($Codex.Used) of $Budget Codex reviews. Stop and report instead of requesting another."
}

$Text = $Trigger
if (-not [string]::IsNullOrWhiteSpace($Instructions)) { $Text += "`n`n" + $Instructions.Trim() }

$BodyFile = Join-Path ([System.IO.Path]::GetTempPath()) "codex-review-$PullRequest-$PID.json"
try {
    [System.IO.File]::WriteAllText($BodyFile, (@{ body = $Text } | ConvertTo-Json -Compress), $Utf8)
    $Posted = Invoke-Gh @('api', '--method', 'POST', "repos/$Repository/issues/$PullRequest/comments",
        '--input', $BodyFile) | ConvertFrom-Json
} finally {
    Remove-Item -LiteralPath $BodyFile -ErrorAction SilentlyContinue
}

# Read back what GitHub stored, not what was sent.
$Stored = Invoke-Gh @('api', "repos/$Repository/issues/comments/$($Posted.id)") | ConvertFrom-Json
if (($Stored.body -replace "`r`n", "`n") -ne $Text) {
    throw "The stored comment differs from what was sent: $($Stored.html_url)"
}
$Codex = Get-CodexState
Write-Result 'requested' @{ comment_url = $Stored.html_url }
