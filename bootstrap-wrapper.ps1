$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

$version = '8.9'
$base = "https://raw.githubusercontent.com/gradle/gradle/v$version.0"

function Get-OfficialChecksum {
    param([string]$Url)

    $tempFile = [System.IO.Path]::GetTempFileName()

    try {
        Invoke-WebRequest -UseBasicParsing `
            -Uri $Url -OutFile $tempFile

        $content = [System.IO.File]::ReadAllText($tempFile)
        $hash = ($content.Trim() -split '\s+')[0]

        if ($hash -notmatch '^[a-fA-F0-9]{64}$') {
            throw "Invalid SHA-256 checksum received."
        }

        return $hash.ToLowerInvariant()
    }
    finally {
        Remove-Item $tempFile -Force -ErrorAction SilentlyContinue
    }
}

$jar = Join-Path $PSScriptRoot 'gradle\wrapper\gradle-wrapper.jar'

New-Item -ItemType Directory `
    -Path (Split-Path $jar) -Force | Out-Null

Write-Host "Downloading Gradle wrapper..."

Invoke-WebRequest -UseBasicParsing `
    "$base/gradle/wrapper/gradle-wrapper.jar" `
    -OutFile "$jar.tmp"

$expected = Get-OfficialChecksum `
    "https://services.gradle.org/distributions/gradle-$version-wrapper.jar.sha256"

$actual = (Get-FileHash -Path "$jar.tmp" `
    -Algorithm SHA256).Hash.ToLowerInvariant()

if ($actual -ne $expected) {
    Remove-Item "$jar.tmp" -Force
    throw 'Wrapper checksum mismatch. Do not run it.'
}

Move-Item "$jar.tmp" $jar -Force

Write-Host "Wrapper JAR checksum verified."

Invoke-WebRequest -UseBasicParsing `
    "$base/gradlew" `
    -OutFile (Join-Path $PSScriptRoot 'gradlew')

Invoke-WebRequest -UseBasicParsing `
    "$base/gradlew.bat" `
    -OutFile (Join-Path $PSScriptRoot 'gradlew.bat')

Write-Host "Retrieving Gradle distribution checksum..."

$distributionHash = Get-OfficialChecksum `
    "https://services.gradle.org/distributions/gradle-$version-bin.zip.sha256"

$properties = Join-Path $PSScriptRoot `
    'gradle\wrapper\gradle-wrapper.properties'

$lines = Get-Content $properties |
    Where-Object { $_ -notlike 'distributionSha256Sum=*' }

($lines + "distributionSha256Sum=$distributionHash") |
    Set-Content $properties -Encoding ASCII

Write-Host "Gradle distribution checksum configured."
Write-Host "Gradle wrapper installation successful."
