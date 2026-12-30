$ErrorActionPreference = 'Stop'

$composeFile = Join-Path $PSScriptRoot 'keycloak-compose.yml'
$project = 'fileprocessor-keycloak'
$credentialDirectory = Join-Path $env:LOCALAPPDATA 'FileProcessorDev\Keycloak'
$adminFile = Join-Path $credentialDirectory 'admin.clixml'
$userFile = Join-Path $credentialDirectory 'user.clixml'

function Get-LocalCredential([string] $path, [string] $username) {
    if (Test-Path -LiteralPath $path) {
        $credential = Import-Clixml -LiteralPath $path
        if ($credential -isnot [System.Management.Automation.PSCredential] -or
            $credential.UserName -ne $username) {
            throw "Unexpected credential data in '$path'."
        }
        return $credential
    }

    $password = ConvertTo-SecureString ([guid]::NewGuid().ToString('N')) -AsPlainText -Force
    $credential = [System.Management.Automation.PSCredential]::new($username, $password)
    $credential | Export-Clixml -LiteralPath $path
    return $credential
}

New-Item -ItemType Directory -Path $credentialDirectory -Force | Out-Null
$admin = Get-LocalCredential $adminFile 'fileprocessor-admin'
$user = Get-LocalCredential $userFile 'fileprocessor-local'
$previousAdminName = $env:KEYCLOAK_ADMIN_USERNAME
$previousAdminPassword = $env:KEYCLOAK_ADMIN_PASSWORD
$env:KEYCLOAK_ADMIN_USERNAME = $admin.UserName
$env:KEYCLOAK_ADMIN_PASSWORD = $admin.GetNetworkCredential().Password
$port = if ([string]::IsNullOrWhiteSpace($env:KEYCLOAK_PORT)) { '8081' } else { $env:KEYCLOAK_PORT }

try {
    docker compose -p $project -f $composeFile up -d
    if ($LASTEXITCODE -ne 0) {
        throw 'Starting local Keycloak failed.'
    }

    $issuer = "http://localhost:$port/realms/fileprocessor"
    $ready = $false
    for ($attempt = 0; $attempt -lt 90; $attempt++) {
        try {
            $discovery = Invoke-RestMethod -Uri "$issuer/.well-known/openid-configuration" -TimeoutSec 3
            if ($discovery.issuer -ne $issuer) {
                throw "Keycloak returned an unexpected issuer: $($discovery.issuer)"
            }
            $ready = $true
            break
        } catch {
            if ($attempt -eq 89) {
                throw "Local Keycloak did not become ready: $($_.Exception.Message)"
            }
            Start-Sleep -Seconds 2
        }
    }
    if (-not $ready) {
        throw 'Local Keycloak did not become ready.'
    }

    docker compose -p $project -f $composeFile exec -T keycloak /opt/keycloak/bin/kcadm.sh `
        config credentials --server http://localhost:8080 --realm master `
        --user $admin.UserName --password $admin.GetNetworkCredential().Password
    if ($LASTEXITCODE -ne 0) {
        throw 'Local Keycloak administrator login failed. Existing credentials or container state may not match.'
    }

    $usersJson = docker compose -p $project -f $composeFile exec -T keycloak /opt/keycloak/bin/kcadm.sh `
        get users -r fileprocessor -q "username=$($user.UserName)" --fields id,username
    if ($LASTEXITCODE -ne 0) {
        throw 'Listing local Keycloak users failed.'
    }
    $matchingUsers = @(ConvertFrom-Json -InputObject ($usersJson -join "`n") |
        Where-Object { $_.username -eq $user.UserName })
    if ($matchingUsers.Count -gt 1) {
        throw 'Multiple local Keycloak users have the expected username.'
    }
    if ($matchingUsers.Count -eq 0) {
        docker compose -p $project -f $composeFile exec -T keycloak /opt/keycloak/bin/kcadm.sh `
            create users -r fileprocessor -s "username=$($user.UserName)" -s enabled=true `
            -s firstName=Local -s lastName=Developer -s email=local@example.invalid -s emailVerified=true
        if ($LASTEXITCODE -ne 0) {
            throw 'Creating the local Keycloak user failed.'
        }
        docker compose -p $project -f $composeFile exec -T keycloak /opt/keycloak/bin/kcadm.sh `
            set-password -r fileprocessor --username $user.UserName `
            --new-password $user.GetNetworkCredential().Password
        if ($LASTEXITCODE -ne 0) {
            throw 'Setting the local Keycloak user password failed.'
        }
    } else {
        $userId = $matchingUsers[0].id
        if ([string]::IsNullOrWhiteSpace($userId)) {
            throw 'The local Keycloak user has no identifier.'
        }
        $credentialsJson = docker compose -p $project -f $composeFile exec -T keycloak /opt/keycloak/bin/kcadm.sh `
            get "users/$userId/credentials" -r fileprocessor --fields type
        if ($LASTEXITCODE -ne 0) {
            throw 'Checking the local Keycloak user credentials failed.'
        }
        $passwordCredentials = @(ConvertFrom-Json -InputObject ($credentialsJson -join "`n") |
            Where-Object { $_.type -eq 'password' })
        if ($passwordCredentials.Count -eq 0) {
            throw 'The local Keycloak user has no password. Set one in the Keycloak admin console before retrying.'
        }
    }

    Write-Output "Local Keycloak is ready: $issuer"
    Write-Output "Local user credentials are protected in: $userFile"
} finally {
    $env:KEYCLOAK_ADMIN_USERNAME = $previousAdminName
    $env:KEYCLOAK_ADMIN_PASSWORD = $previousAdminPassword
}
