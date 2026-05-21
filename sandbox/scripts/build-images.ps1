#requires -Version 5.1
# Windows / Docker Desktop 용. WSL2 backend 권장.
$ErrorActionPreference = "Stop"

Push-Location (Join-Path $PSScriptRoot "..")
try {
    docker build -t algostudy-sandbox-python:latest     -f Dockerfile.python     .
    docker build -t algostudy-sandbox-java:latest       -f Dockerfile.java       .
    docker build -t algostudy-sandbox-javascript:latest -f Dockerfile.javascript .

    Write-Host "[ok] sandbox images built:" -ForegroundColor Green
    docker images "algostudy-sandbox-*"
}
finally {
    Pop-Location
}
