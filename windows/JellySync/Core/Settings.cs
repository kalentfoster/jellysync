using System.Text.Json;
using System.Text.Json.Serialization;

namespace JellySync.Core;

/// <summary>Per-show setting. Count null = use the default, 0 = skip this show.</summary>
public sealed class ShowRule
{
    public string SeriesId { get; set; } = "";
    public string Name { get; set; } = "";
    public bool Pinned { get; set; }
    public int? Count { get; set; }
}

public sealed class AppSettings
{
    // Account
    public string ServerUrl { get; set; } = "";
    public string? Token { get; set; }
    public string? UserId { get; set; }
    public string UserName { get; set; } = "";
    public string ServerName { get; set; } = "";
    public string DeviceId { get; set; } = Guid.NewGuid().ToString("N");

    // What to download
    public int MovieCount { get; set; } = 20;
    public int DefaultEpisodes { get; set; } = 3;
    public bool UseNextUp { get; set; } = true;
    public int NextUpDays { get; set; } = 60;
    public Dictionary<string, ShowRule> Shows { get; set; } = new();

    // Sync
    public int SyncHour { get; set; } = 2;
    public bool WakeToSync { get; set; } = true;
    public bool OnlyOnAcPower { get; set; } = true;
    public bool StartWithWindows { get; set; } = true;

    // Storage
    public string DownloadFolder { get; set; } = AppPaths.DefaultDownloadFolder;
    public int CapGb { get; set; }

    // Last sync
    public long LastSyncTime { get; set; }
    public string LastSyncSummary { get; set; } = "";
    public bool LastSyncOk { get; set; } = true;
    public bool TrayHintShown { get; set; }

    [JsonIgnore]
    public bool IsSignedIn =>
        !string.IsNullOrEmpty(Token) && !string.IsNullOrEmpty(UserId) && !string.IsNullOrEmpty(ServerUrl);
}

public static class Settings
{
    private static readonly object Lock = new();
    private static readonly JsonSerializerOptions Options = new() { WriteIndented = true };

    public static AppSettings Current { get; private set; } = new();

    public static void Load()
    {
        try
        {
            if (File.Exists(AppPaths.SettingsFile))
            {
                Current = JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(AppPaths.SettingsFile), Options) ?? new AppSettings();
            }
        }
        catch (Exception e)
        {
            Log.Error(e, "loading settings");
            Current = new AppSettings();
        }
        if (string.IsNullOrEmpty(Current.DeviceId)) Current.DeviceId = Guid.NewGuid().ToString("N");
        if (string.IsNullOrWhiteSpace(Current.DownloadFolder)) Current.DownloadFolder = AppPaths.DefaultDownloadFolder;
        Save();
    }

    public static void Save()
    {
        lock (Lock)
        {
            try
            {
                FileUtil.WriteAtomic(AppPaths.SettingsFile, JsonSerializer.Serialize(Current, Options));
            }
            catch (Exception e)
            {
                Log.Error(e, "saving settings");
            }
        }
    }

    public static void Update(Action<AppSettings> change)
    {
        lock (Lock)
        {
            change(Current);
        }
        Save();
    }

    public static void SetShowRule(ShowRule rule)
    {
        Update(s =>
        {
            if (!rule.Pinned && rule.Count == null) s.Shows.Remove(rule.SeriesId);
            else s.Shows[rule.SeriesId] = rule;
        });
    }

    public static void SignOut()
    {
        Update(s =>
        {
            s.Token = null;
            s.UserId = null;
        });
    }
}
