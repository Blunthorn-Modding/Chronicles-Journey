param(
    [ValidateSet('build', 'test', 'publish', 'tasks')][string]$Task = 'build',
    [ValidateSet('all','1.21.1','1.21.10')][string]$Minecraft = 'all',
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$workspace = Split-Path $PSScriptRoot -Parent
$portableGradle = Join-Path $workspace 'tools/gradle-8.14.3/bin/gradle.bat'
$portableJava = Join-Path $workspace 'tools/java/current'
$savedJava = $env:JAVA_HOME
$savedGradle = $env:GRADLE_USER_HOME
$savedDebug = $env:DEBUG
try {
    $env:DEBUG = $null
    if (!$env:JAVA_HOME -and (Test-Path -LiteralPath $portableJava)) { $env:JAVA_HOME = $portableJava }
    if (!$env:GRADLE_USER_HOME -and (Test-Path -LiteralPath (Join-Path $workspace 'cache/gradle'))) {
        $env:GRADLE_USER_HOME = Join-Path $workspace 'cache/gradle'
    }
    $gradle = Join-Path $PSScriptRoot 'gradlew.bat'
    if (Test-Path -LiteralPath $portableGradle) { $gradle = $portableGradle }
    $gradleArgs = @('-p', $PSScriptRoot, '--console=plain', '--no-daemon', '--no-parallel', '--max-workers=1', '-Dorg.gradle.jvmargs=-Xmx2G')
    if ($Offline) { $gradleArgs += '--offline' }
    if ($Task -eq 'publish') {
        if (!(Select-String -LiteralPath (Join-Path $PSScriptRoot 'gradle/minecraft.gradle') -SimpleMatch 'mavenJava(MavenPublication)' -Quiet)) {
            throw 'Publish Core from the Chronicle repository first. Companion publication is a separate release decision.'
        }
        $gradleArgs += 'publishMavenJavaPublicationToWorkspaceRepository'
    } else { $gradleArgs += $Task }
    if ($Minecraft -ne 'all') { $gradleArgs[-1] = ':' + $Minecraft + ':' + $gradleArgs[-1] }
    & $gradle @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE" }
} finally {
    $env:JAVA_HOME = $savedJava
    $env:GRADLE_USER_HOME = $savedGradle
    $env:DEBUG = $savedDebug
}
