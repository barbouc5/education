cd param(
    [ValidateSet("docker-compose", "kubernetes", "openshift")]
    [string] $Environment = "kubernetes",

    [string] $Suite = "kubernetes_navigation.robot",

    [string] $Image = "marketsquare/robotframework-browser:18.9.1"
)

$ErrorActionPreference = "Stop"

$e2eRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$configMap = @{
    "docker-compose" = "docker_compose.py"
    "kubernetes" = "kubernetes.py"
    "openshift" = "openshift.py"
}
$resultMap = @{
    "docker-compose" = Join-Path $e2eRoot "results\docker-compose"
    "kubernetes" = Join-Path $e2eRoot "results-k8s"
    "openshift" = Join-Path $e2eRoot "results-openshift"
}

$containerName = "edupilot-robot-$Environment-$([Guid]::NewGuid().ToString('N').Substring(0, 8))"
$configFile = $configMap[$Environment]
$resultsDir = $resultMap[$Environment]

New-Item -ItemType Directory -Force $resultsDir | Out-Null

try {
    docker create --name $containerName $Image bash -lc "mkdir -p /home/pwuser/results && robot --variablefile /tmp/config/$configFile --outputdir /home/pwuser/results /tmp/tests/$Suite"
    docker cp (Join-Path $e2eRoot "tests") "${containerName}:/tmp/tests"
    docker cp (Join-Path $e2eRoot "resources") "${containerName}:/tmp/resources"
    docker cp (Join-Path $e2eRoot "config") "${containerName}:/tmp/config"
    docker start -a $containerName

    $exitCode = docker inspect $containerName --format "{{.State.ExitCode}}"
    docker cp "${containerName}:/home/pwuser/results/." $resultsDir

    if ($exitCode -ne "0") {
        throw "Robot Framework failed with exit code $exitCode. Reports are in $resultsDir."
    }
}
finally {
    docker rm $containerName 2>$null | Out-Null
}
