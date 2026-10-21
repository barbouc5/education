[CmdletBinding()]
param(
    [Alias('Directory')]
    [string]$OutputDirectory = (Join-Path (Join-Path (Split-Path -Parent $PSScriptRoot) '.edupilot-secrets') 'integration'),
    # Docker Hub official Alpine 3.20 OCI index, pinned to a multi-architecture digest.
    [string]$DockerOpenSslImage = 'alpine:3.20@sha256:d9e853e87e55526f6b2917df91a2115c36dd7c696a35be12163d44e6e2a4b6bc',
    [switch]$Force,
    [switch]$ConfirmOverwrite
)

$ErrorActionPreference = 'Stop'
if ((Split-Path -Leaf $OutputDirectory.TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar)) -ne 'integration') {
    throw 'OutputDirectory must be a dedicated directory named integration.'
}
$privateKey = Join-Path $OutputDirectory 'runner-ed25519-private.der'
$publicKey = Join-Path $OutputDirectory 'runner-ed25519-public.der'
$temporaryPrivate = Join-Path $OutputDirectory ('.runner-ed25519-private-' + [guid]::NewGuid().ToString('N') + '.der')
$temporaryPublic = Join-Path $OutputDirectory ('.runner-ed25519-public-' + [guid]::NewGuid().ToString('N') + '.der')
$derivedPublic = Join-Path $OutputDirectory ('.runner-ed25519-public-check-' + [guid]::NewGuid().ToString('N') + '.der')

function Remove-TemporaryKeys {
    Remove-Item -LiteralPath $temporaryPrivate, $temporaryPublic, $derivedPublic -Force -ErrorAction SilentlyContinue
}

$existing = @(@($privateKey, $publicKey) | Where-Object { Test-Path -LiteralPath $_ })
if ($existing.Count -gt 0) {
    if (-not ($Force -and $ConfirmOverwrite)) {
        throw 'Integration keys already exist. Refusing to overwrite; use -Force -ConfirmOverwrite explicitly.'
    }
    Remove-Item -LiteralPath $existing -Force
}

# Only the dedicated integration subdirectory is created or inspected. The
# parent .edupilot-secrets directory can contain unrelated active credentials.
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$resolvedDirectory = (Resolve-Path -LiteralPath $OutputDirectory).Path

try {
    $localOpenSsl = Get-Command openssl -ErrorAction SilentlyContinue
    if ($null -ne $localOpenSsl) {
        & $localOpenSsl.Source version | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'Local OpenSSL cannot be executed.' }
        & $localOpenSsl.Source genpkey -algorithm ED25519 -outform DER -out $temporaryPrivate
        if ($LASTEXITCODE -ne 0) { throw 'Local private-key generation failed.' }
        & $localOpenSsl.Source pkey -inform DER -in $temporaryPrivate -pubout -outform DER -out $temporaryPublic
        if ($LASTEXITCODE -ne 0) { throw 'Local public-key generation failed.' }
        & $localOpenSsl.Source pkey -inform DER -in $temporaryPrivate -pubout -outform DER -out $derivedPublic
        if ($LASTEXITCODE -ne 0) { throw 'Local public-key verification failed.' }
        if ((Get-FileHash -Algorithm SHA256 -LiteralPath $temporaryPublic).Hash -ne
            (Get-FileHash -Algorithm SHA256 -LiteralPath $derivedPublic).Hash) {
            throw 'Generated public key does not match the generated private key.'
        }
        Remove-Item -LiteralPath $derivedPublic -Force
        $generator = 'OpenSSL local'
    }
    else {
        if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
            throw 'Local OpenSSL is unavailable and Docker is unavailable for the temporary generator.'
        }
        & docker version --format '{{.Server.Version}}' | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'Docker Desktop is unavailable.' }

        # Pulling an immutable digest verifies that Docker obtained exactly this OCI image.
        & docker pull $DockerOpenSslImage | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'The pinned temporary OpenSSL image could not be pulled.' }
        & docker image inspect $DockerOpenSslImage | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'The pinned temporary OpenSSL image could not be inspected locally.' }

        # --mount uses the resolved Windows host path. The first test confirms the
        # Docker Desktop bind mount before OpenSSL writes anything.
        $mount = "type=bind,src=$resolvedDirectory,dst=/keys"
        & docker run --rm --mount $mount --entrypoint sh $DockerOpenSslImage -ec 'test -d /keys'
        if ($LASTEXITCODE -ne 0) { throw 'Docker Desktop could not bind-mount the integration key directory.' }

        # This disposable container gets OpenSSL transiently. It writes only DER
        # PKCS#8 (private) and DER SPKI/X.509 (public) files in the bind mount.
        $containerCommand = @'
set -eu
apk add --no-cache openssl >/dev/null
umask 077
openssl version >/dev/null
openssl genpkey -algorithm ED25519 -outform DER -out /keys/TEMP_PRIVATE
openssl pkey -inform DER -in /keys/TEMP_PRIVATE -pubout -outform DER -out /keys/TEMP_PUBLIC
openssl pkey -inform DER -in /keys/TEMP_PRIVATE -pubout -outform DER -out /keys/TEMP_DERIVED_PUBLIC
cmp -s /keys/TEMP_PUBLIC /keys/TEMP_DERIVED_PUBLIC
rm -f /keys/TEMP_DERIVED_PUBLIC
test -s /keys/TEMP_PRIVATE
test -s /keys/TEMP_PUBLIC
'@.Replace('TEMP_PRIVATE', [IO.Path]::GetFileName($temporaryPrivate)).Replace('TEMP_PUBLIC', [IO.Path]::GetFileName($temporaryPublic)).Replace('TEMP_DERIVED_PUBLIC', [IO.Path]::GetFileName($derivedPublic))
        & docker run --rm --mount $mount --entrypoint sh $DockerOpenSslImage -ec $containerCommand
        if ($LASTEXITCODE -ne 0) { throw 'Temporary Docker OpenSSL generation or public-key verification failed.' }
        $generator = 'OpenSSL dans un conteneur Docker temporaire'
    }

    if (-not (Test-Path -LiteralPath $temporaryPrivate -PathType Leaf) -or
        -not (Test-Path -LiteralPath $temporaryPublic -PathType Leaf)) {
        throw 'Generated DER files are incomplete.'
    }
    Move-Item -LiteralPath $temporaryPrivate -Destination $privateKey -ErrorAction Stop
    Move-Item -LiteralPath $temporaryPublic -Destination $publicKey -ErrorAction Stop
    Write-Host "Integration Ed25519 key pair created with $generator. Private-key content was not displayed."
}
catch {
    Remove-TemporaryKeys
    throw
}
