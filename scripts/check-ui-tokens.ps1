$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$allowlistPath = Join-Path $repoRoot "scripts\check-ui-tokens.allowlist"

$allowed = @{}
foreach ($raw in [System.IO.File]::ReadAllLines($allowlistPath, [System.Text.Encoding]::UTF8)) {
    $line = $raw.Trim()
    if (-not $line -or $line.StartsWith("#")) {
        continue
    }
    $parts = $line.Split([char]'|', 3)
    $check = $parts[0]
    $path = $parts[1]
    $reason = $parts[2]
    $key = "$check|$path"
    if (-not $allowed.ContainsKey($key)) {
        $allowed[$key] = $reason
    }
}

if (-not ("LyraTokenCommentStripper" -as [type])) {
    Add-Type -TypeDefinition @"
using System.Text;

public static class LyraTokenCommentStripper
{
    public static string WithoutComments(string source)
    {
        var output = new StringBuilder(source);
        string state = "code";
        int i = 0;
        int n = source.Length;
        while (i < n)
        {
            char c = source[i];
            char nxt = (i + 1 < n) ? source[i + 1] : '\0';
            if (state == "code")
            {
                if (c == '"')
                {
                    if (i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"')
                    {
                        state = "raw_string";
                        i += 3;
                        continue;
                    }
                    state = "string";
                }
                else if (c == '\'')
                {
                    state = "char";
                }
                else if (c == '/' && nxt == '/')
                {
                    output[i] = ' ';
                    output[i + 1] = ' ';
                    state = "line_comment";
                    i += 2;
                    continue;
                }
                else if (c == '/' && nxt == '*')
                {
                    output[i] = ' ';
                    output[i + 1] = ' ';
                    state = "block_comment";
                    i += 2;
                    continue;
                }
            }
            else if (state == "string" || state == "char")
            {
                if (c == '\\')
                {
                    i += 2;
                    continue;
                }
                if ((state == "string" && c == '"') || (state == "char" && c == '\''))
                {
                    state = "code";
                }
            }
            else if (state == "raw_string")
            {
                if (i + 2 < n && source[i] == '"' && source[i + 1] == '"' && source[i + 2] == '"')
                {
                    state = "code";
                    i += 3;
                    continue;
                }
            }
            else if (state == "line_comment")
            {
                if (c == '\n')
                {
                    state = "code";
                }
                else
                {
                    output[i] = ' ';
                }
            }
            else if (state == "block_comment")
            {
                if (c == '*' && nxt == '/')
                {
                    output[i] = ' ';
                    output[i + 1] = ' ';
                    state = "code";
                    i += 2;
                    continue;
                }
                if (c != '\n')
                {
                    output[i] = ' ';
                }
            }
            i++;
        }
        return output.ToString();
    }
}
"@
}

$rules = @(
    @{ Name = "shape"; Pattern = [regex]::new('\bRoundedCornerShape\s*\(\s*\d+(?:\.\d+)?\.dp\b') },
    @{ Name = "font";  Pattern = [regex]::new('\bfontSize\s*=\s*\d+(?:\.\d+)?\.sp\b') },
    @{ Name = "tonal"; Pattern = [regex]::new('\btonalElevation\s*=') }
)

$sourceRoots = @(
    (Join-Path $repoRoot "app\src\main\java\app\lyra\music\ui")
)

$failures = [System.Collections.Generic.List[string]]::new()
$rootPrefix = $repoRoot.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar

foreach ($sourceRoot in $sourceRoots) {
    $ktFiles = Get-ChildItem -Path $sourceRoot -Recurse -Filter "*.kt" -File |
        ForEach-Object {
            $rel = $_.FullName.Substring($rootPrefix.Length).Replace('\', '/')
            [PSCustomObject]@{ FullName = $_.FullName; Relative = $rel }
        } |
        Sort-Object Relative

    foreach ($file in $ktFiles) {
        if ($file.Relative.Contains("/ui/theme/")) {
            continue
        }
        $rawSource = [System.IO.File]::ReadAllText($file.FullName, [System.Text.Encoding]::UTF8)
        $cleanSource = [LyraTokenCommentStripper]::WithoutComments($rawSource)
        foreach ($rule in $rules) {
            if ($allowed.ContainsKey("$($rule.Name)|$($file.Relative)")) {
                continue
            }
            foreach ($m in $rule.Pattern.Matches($cleanSource)) {
                $prefix = $cleanSource.Substring(0, $m.Index)
                $lineNum = ($prefix.Length - $prefix.Replace("`n", "").Length) + 1
                $failures.Add("$($file.Relative):$($lineNum): raw $($rule.Name) token")
            }
        }
    }
}

if ($failures.Count -gt 0) {
    [Console]::Error.WriteLine("UI token check failed:")
    foreach ($failure in $failures) {
        [Console]::Error.WriteLine($failure)
    }
    exit 1
}

Write-Output "UI token check passed."
foreach ($entry in ($allowed.GetEnumerator() | Sort-Object { $_.Key.Split('|', 2)[1] })) {
    $path = $entry.Key.Split('|', 2)[1]
    Write-Output "Allowed ${path}: $($entry.Value)"
}
