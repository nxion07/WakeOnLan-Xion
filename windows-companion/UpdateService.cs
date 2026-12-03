using System.Diagnostics;
using System.Net.Http.Headers;
using System.Reflection;

namespace WakeUpOnLanXion.Companion;

public static class UpdateService
{
    public const string GitHubRepo = "nxion07/WakeOnLan-Xion";

    private static readonly HttpClient Http = new()
    {
        Timeout = TimeSpan.FromSeconds(20)
    };

    static UpdateService()
    {
        Http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("WakeUpOnLan-xion", CurrentVersionString));
    }

    public static Version CurrentVersion =>
        Assembly.GetExecutingAssembly().GetName().Version ?? new Version(1, 0, 0);

    public static string CurrentVersionString =>
        $"{CurrentVersion.Major}.{CurrentVersion.Minor}.{CurrentVersion.Build}";

    public static bool IsConfigured =>
        !string.IsNullOrWhiteSpace(GitHubRepo) && !GitHubRepo.StartsWith("OWNER/", StringComparison.OrdinalIgnoreCase);

    public static async Task CheckForUpdatesAsync(bool manual, NotifyIcon? trayIcon = null)
    {
        if (!IsConfigured)
        {
            if (manual)
            {
                MessageBox.Show(
                    "GitHub repository is not configured yet.",
                    "WakeUpOnLan-xion Updates",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Information
                );
            }
            return;
        }

        try
        {
            // Follow https://github.com/<repo>/releases/latest redirect (avoids api.github.com 60/hr rate limit)
            var latestPageUrl = $"https://github.com/{GitHubRepo}/releases/latest";
            using var req = new HttpRequestMessage(HttpMethod.Head, latestPageUrl);
            using var resp = await Http.SendAsync(req);
            if (!resp.IsSuccessStatusCode)
            {
                if (manual)
                {
                    MessageBox.Show(
                        $"Could not check for updates (HTTP {(int)resp.StatusCode}).",
                        "WakeUpOnLan-xion Updates",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Warning
                    );
                }
                return;
            }

            var finalUrl = resp.RequestMessage?.RequestUri?.ToString() ?? string.Empty;
            var tagSegment = finalUrl.Split('/').LastOrDefault() ?? string.Empty;
            var versionText = tagSegment.TrimStart('v', 'V');

            if (!Version.TryParse(versionText, out var latestVersion))
            {
                if (manual)
                {
                    MessageBox.Show(
                        "No published releases found yet.",
                        "WakeUpOnLan-xion Updates",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Information
                    );
                }
                return;
            }

            if (latestVersion <= CurrentVersion)
            {
                if (manual)
                {
                    MessageBox.Show(
                        $"You are on the latest version (v{CurrentVersionString}).",
                        "WakeUpOnLan-xion Updates",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Information
                    );
                }
                return;
            }

            var exeDownloadUrl = $"https://github.com/{GitHubRepo}/releases/download/{tagSegment}/WakeUpOnLan-xion.exe";

            var answer = MessageBox.Show(
                $"A new version (v{latestVersion}) is available (current: v{CurrentVersionString}).\n\nDownload and install now?",
                "WakeUpOnLan-xion Update Available",
                MessageBoxButtons.YesNo,
                MessageBoxIcon.Question
            );

            if (answer != DialogResult.Yes) return;

            trayIcon?.ShowBalloonTip(3000, "WakeUpOnLan-xion", $"Downloading v{latestVersion}...", ToolTipIcon.Info);
            await DownloadAndApplyUpdateAsync(exeDownloadUrl);
        }
        catch (Exception ex)
        {
            AppLogger.Error($"Update check failed: {ex.Message}");
            if (manual)
            {
                MessageBox.Show(
                    $"Update check failed: {ex.Message}",
                    "WakeUpOnLan-xion Updates",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Error
                );
            }
        }
    }

    private static async Task DownloadAndApplyUpdateAsync(string downloadUrl)
    {
        var currentExe = Environment.ProcessPath;
        if (string.IsNullOrEmpty(currentExe))
        {
            throw new InvalidOperationException("Cannot determine current executable path.");
        }

        var tempExe = Path.Combine(Path.GetTempPath(), $"WakeUpOnLan-xion-update-{Guid.NewGuid():N}.exe");
        await using (var remote = await Http.GetStreamAsync(downloadUrl))
        await using (var local = File.Create(tempExe))
        {
            await remote.CopyToAsync(local);
        }

        var scriptPath = Path.Combine(Path.GetTempPath(), $"update-wakeuponlan-{Guid.NewGuid():N}.ps1");
        var pid = Environment.ProcessId;
        var script = $$"""
            $pidToWait = {{pid}}
            while (Get-Process -Id $pidToWait -ErrorAction SilentlyContinue) {
                Start-Sleep -Milliseconds 250
            }
            Move-Item -Force -Path "{{tempExe}}" -Destination "{{currentExe}}"
            Start-Process -FilePath "{{currentExe}}"
            Remove-Item -Force -Path $MyInvocation.MyCommand.Path -ErrorAction SilentlyContinue
            """;

        await File.WriteAllTextAsync(scriptPath, script);

        Process.Start(new ProcessStartInfo("powershell.exe", $"-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"{scriptPath}\"")
        {
            CreateNoWindow = true,
            UseShellExecute = false
        });

        Application.Exit();
    }
}
