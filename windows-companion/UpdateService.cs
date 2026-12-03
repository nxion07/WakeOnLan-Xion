using System.Diagnostics;
using System.Net.Http.Headers;
using System.Reflection;
using System.Text.Json;

namespace WakeUpOnLanXion.Companion;

public static class UpdateService
{
    // Update this to "username/repo" once your GitHub repository is created.
    public const string GitHubRepo = "nxion07/WakeOnLan-Xion";

    private static readonly HttpClient Http = new()
    {
        Timeout = TimeSpan.FromSeconds(20)
    };

    static UpdateService()
    {
        Http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("WakeUpOnLan-xion", CurrentVersionString));
        Http.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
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
                    "GitHub repository is not configured yet.\nSet UpdateService.GitHubRepo to \"your-username/WakeOnLan-Xion\".",
                    "WakeUpOnLan-xion Updates",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Information
                );
            }
            return;
        }

        try
        {
            var url = $"https://api.github.com/repos/{GitHubRepo}/releases/latest";
            using var resp = await Http.GetAsync(url);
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

            using var stream = await resp.Content.ReadAsStreamAsync();
            using var doc = await JsonDocument.ParseAsync(stream);
            var root = doc.RootElement;

            var tag = root.GetProperty("tag_name").GetString()?.TrimStart('v', 'V') ?? "0.0.0";
            if (!Version.TryParse(tag, out var latestVersion))
            {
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

            string? exeDownloadUrl = null;
            if (root.TryGetProperty("assets", out var assets))
            {
                foreach (var asset in assets.EnumerateArray())
                {
                    var name = asset.GetProperty("name").GetString() ?? "";
                    if (name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                    {
                        exeDownloadUrl = asset.GetProperty("browser_download_url").GetString();
                        break;
                    }
                }
            }

            if (string.IsNullOrEmpty(exeDownloadUrl))
            {
                if (manual)
                {
                    MessageBox.Show(
                        $"Update v{latestVersion} is available, but no .exe asset was found in the release.",
                        "WakeUpOnLan-xion Updates",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Information
                    );
                }
                return;
            }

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
