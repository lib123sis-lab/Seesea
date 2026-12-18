# SPDX-License-Identifier: LGPL-2.1-or-later
# Thin wrapper around tools/ci/run_checks.mjs so Windows users can run the host gate with pwsh.
# Usage: pwsh -File tools/ci/run_checks.ps1 [-SkipPython]
param([switch]$SkipPython)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$args = @((Join-Path $root 'tools\ci\run_checks.mjs'))
if ($SkipPython) { $args += '--skip-python' }
node @args
exit $LASTEXITCODE