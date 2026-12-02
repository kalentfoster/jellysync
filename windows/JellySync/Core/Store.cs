using System.Text.Json;
using System.Text.Json.Serialization;

namespace JellySync.Core;

/// <summary>What's on this PC, watch progress waiting to be sent, and sync status.</summary>
public static class Store
{
    private static readonly object Lock = new();
    private static readonly JsonSerializerOptions Options = new()
    {
        Converters = { new JsonStringEnumConverter() },
    };

    private static List<Download> downloads = new();
    private static List<PlaybackReport> pending = new();

    public static SyncState Sync { get; private set; } = new();

    /// <summary>Raised (on any thread) when downloads or sync status change.</summary>
    public static event Action? Changed;

    public static IReadOnlyList<Download> Downloads
    {
        get
        {
            lock (Lock) return downloads.ToList();
        }
    }

    public static void Load()
    {
        lock (Lock)
        {
            // Anything that was mid-download when the app last closed goes back in the queue.
            downloads = Read<Download>(AppPaths.DownloadsFile)
                .Select(d => d.Status == DownloadStatus.Downloading ? d with { Status = DownloadStatus.Queued } : d)
                .ToList();
            pending = Read<PlaybackReport>(AppPaths.PendingFile);
        }
    }

    private static List<T> Read<T>(string path)
    {
        try
        {
            if (!File.Exists(path)) return new List<T>();
            return JsonSerializer.Deserialize<List<T>>(File.ReadAllText(path), Options) ?? new List<T>();
        }
        catch (Exception e)
        {
            Log.Error(e, "reading " + path);
            return new List<T>();
        }
    }

    private static void SaveDownloads()
    {
        try
        {
            FileUtil.WriteAtomic(AppPaths.DownloadsFile, JsonSerializer.Serialize(downloads, Options));
        }
        catch (Exception e)
        {
            Log.Error(e, "saving downloads");
        }
    }

    private static void SavePending()
    {
        try
        {
            FileUtil.WriteAtomic(AppPaths.PendingFile, JsonSerializer.Serialize(pending, Options));
        }
        catch (Exception e)
        {
            Log.Error(e, "saving pending reports");
        }
    }

    private static void RaiseChanged()
    {
        try
        {
            Changed?.Invoke();
        }
        catch (Exception e)
        {
            Log.Error(e, "change listener");
        }
    }

    // ---- downloads ----

    public static Download? Get(string id)
    {
        lock (Lock) return downloads.FirstOrDefault(d => d.Id == id);
    }

    public static void Upsert(Download d)
    {
        lock (Lock)
        {
            int i = downloads.FindIndex(x => x.Id == d.Id);
            if (i >= 0) downloads[i] = d;
            else downloads.Add(d);
            SaveDownloads();
        }
        RaiseChanged();
    }

    public static void Update(string id, Func<Download, Download> change, bool persist = true)
    {
        lock (Lock)
        {
            int i = downloads.FindIndex(x => x.Id == id);
            if (i < 0) return;
            downloads[i] = change(downloads[i]);
            if (persist) SaveDownloads();
        }
        RaiseChanged();
    }

    public static void Remove(string id)
    {
        lock (Lock)
        {
            downloads.RemoveAll(d => d.Id == id);
            SaveDownloads();
        }
        RaiseChanged();
    }

    public static void DeleteFiles(Download d)
    {
        FileUtil.TryDelete(d.FilePath);
        FileUtil.TryDelete(d.FilePath + ".part");
        // Tidy up empty "Season 01" and show folders
        try
        {
            var season = Path.GetDirectoryName(d.FilePath);
            if (d.IsEpisode && season != null && Path.GetFileName(season).StartsWith("Season ") &&
                Directory.Exists(season) && !Directory.EnumerateFileSystemEntries(season).Any())
            {
                Directory.Delete(season);
                var show = Path.GetDirectoryName(season);
                if (show != null && Directory.Exists(show) && !Directory.EnumerateFileSystemEntries(show).Any())
                {
                    Directory.Delete(show);
                }
            }
        }
        catch
        {
            // not important
        }
    }

    // ---- watch progress ----

    public static void RecordPlayback(string id, long positionTicks, bool played)
    {
        lock (Lock)
        {
            int i = downloads.FindIndex(x => x.Id == id);
            bool wasPlayed = i >= 0 && downloads[i].Played;
            if (i >= 0)
            {
                downloads[i] = downloads[i] with { PositionTicks = positionTicks, Played = wasPlayed || played };
                SaveDownloads();
            }
            pending.RemoveAll(p => p.ItemId == id);
            pending.Add(new PlaybackReport
            {
                ItemId = id,
                PositionTicks = positionTicks,
                Played = played || wasPlayed,
                At = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            });
            SavePending();
        }
        RaiseChanged();
    }

    public static List<PlaybackReport> PendingReports()
    {
        lock (Lock) return pending.ToList();
    }

    public static void ClearReport(PlaybackReport r)
    {
        lock (Lock)
        {
            if (pending.Remove(r)) SavePending();
        }
    }

    public static bool HasPending(string id)
    {
        lock (Lock) return pending.Any(p => p.ItemId == id);
    }

    // ---- sync status ----

    public static void SetSync(SyncState s)
    {
        Sync = s;
        RaiseChanged();
    }

    public static void SetLastSync(LastSync r)
    {
        Settings.Update(s =>
        {
            s.LastSyncTime = r.Time;
            s.LastSyncSummary = r.Summary;
            s.LastSyncOk = r.Ok;
        });
        RaiseChanged();
    }

    // ---- storage ----

    public static string DownloadFolder()
    {
        var f = Settings.Current.DownloadFolder;
        return string.IsNullOrWhiteSpace(f) ? AppPaths.DefaultDownloadFolder : f;
    }

    /// <summary>False when the download folder is on a drive that isn't plugged in.</summary>
    public static bool DownloadFolderAvailable()
    {
        var folder = DownloadFolder();
        try
        {
            if (Directory.Exists(folder)) return true;
            var root = Path.GetPathRoot(Path.GetFullPath(folder));
            if (string.IsNullOrEmpty(root) || !Directory.Exists(root)) return false;
            Directory.CreateDirectory(folder);
            return true;
        }
        catch
        {
            return false;
        }
    }
}
