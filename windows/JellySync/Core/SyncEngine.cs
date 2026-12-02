using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;

namespace JellySync.Core;

/// <summary>
/// One sync pass:
///  1. send watch progress made on this PC back to Jellyfin
///  2. work out what should be here (latest movies + next episodes)
///  3. delete what's no longer wanted, download what's missing
/// </summary>
public static class SyncEngine
{
    private static readonly SemaphoreSlim Gate = new(1, 1);
    private static CancellationTokenSource? stopSource;

    /// <summary>Free space to always leave on the drive.</summary>
    private const long ReserveBytes = 2L * 1024 * 1024 * 1024;

    public static bool IsRunning => Gate.CurrentCount == 0;

    /// <summary>Raised on a background thread when a sync finishes.</summary>
    public static event Action<LastSync>? Finished;

    private static long Now() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    public static void RequestStop()
    {
        try
        {
            stopSource?.Cancel();
        }
        catch (ObjectDisposedException)
        {
            // already finished
        }
    }

    public static async Task<LastSync> RunAsync()
    {
        if (!await Gate.WaitAsync(0).ConfigureAwait(false))
        {
            return new LastSync(Now(), "A sync is already running", true);
        }
        var source = new CancellationTokenSource();
        stopSource = source;
        LastSync result;
        try
        {
            using (KeepAwake.Start())
            {
                result = await Task.Run(() => DoRun(source.Token)).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException)
        {
            result = new LastSync(Now(), "Stopped", true);
        }
        catch (Exception e)
        {
            Log.Error(e, "sync");
            result = new LastSync(Now(), "Sync failed: " + e.Message, false);
        }
        finally
        {
            stopSource = null;
            source.Dispose();
            Store.SetSync(new SyncState());
            Gate.Release();
        }
        Store.SetLastSync(result);
        Log.Info("Sync finished: " + result.Summary);
        try
        {
            Finished?.Invoke(result);
        }
        catch (Exception e)
        {
            Log.Error(e, "sync finished listener");
        }
        return result;
    }

    private static void Report(SyncState s) => Store.SetSync(s);

    /// <summary>Send pending watch progress. Throws if the server can't be reached.</summary>
    public static async Task FlushReports(JellyfinClient api, string userId, CancellationToken ct)
    {
        foreach (var r in Store.PendingReports())
        {
            try
            {
                if (r.Played) await api.MarkPlayed(userId, r.ItemId, ct).ConfigureAwait(false);
                else await api.SavePosition(userId, r.ItemId, r.PositionTicks, ct).ConfigureAwait(false);
                Store.ClearReport(r);
            }
            catch (JellyfinException e) when (e.Code == 404)
            {
                Store.ClearReport(r); // the item no longer exists on the server
            }
            catch (JellyfinException e) when (e.Code != 401)
            {
                // keep it and try again next time
            }
        }
    }

    /// <summary>Called when the player closes: send progress now if the server's reachable.</summary>
    public static void FlushInBackground()
    {
        var api = JellyfinClient.FromSettings();
        var userId = Settings.Current.UserId;
        if (api == null || userId == null) return;
        _ = Task.Run(async () =>
        {
            try
            {
                await FlushReports(api, userId, CancellationToken.None).ConfigureAwait(false);
            }
            catch
            {
                // offline: the nightly sync will send it
            }
        });
    }

    private static async Task<LastSync> DoRun(CancellationToken ct)
    {
        long now = Now();
        var s = Settings.Current;
        var api = JellyfinClient.FromSettings();
        if (api == null || s.UserId == null) return new LastSync(now, "Not signed in", false);
        string userId = s.UserId;
        const string signInMessage = "Jellyfin rejected the sign-in. Sign in again in Settings.";

        Report(new SyncState(true, $"Contacting {(string.IsNullOrEmpty(s.ServerName) ? "Jellyfin" : s.ServerName)}…"));
        try
        {
            await api.PublicServerName(ct).ConfigureAwait(false);
        }
        catch (Exception) when (!ct.IsCancellationRequested)
        {
            return new LastSync(now, $"Couldn't reach {api.BaseUrl}. Will try again next time.", false);
        }

        Report(new SyncState(true, "Sending what you've watched…"));
        try
        {
            await FlushReports(api, userId, ct).ConfigureAwait(false);
        }
        catch (JellyfinException e) when (e.Code == 401)
        {
            return new LastSync(now, signInMessage, false);
        }
        catch (Exception) when (!ct.IsCancellationRequested)
        {
            return new LastSync(now, "Lost connection to the server", false);
        }

        // If downloads go to a drive that's unplugged, change nothing.
        if (!Store.DownloadFolderAvailable())
        {
            return new LastSync(now, "Download folder isn't available. Is the drive plugged in? Nothing was changed.", false);
        }

        Report(new SyncState(true, "Working out what to download…"));
        Plan plan;
        try
        {
            plan = await SyncPlanner.Build(api, userId, ct).ConfigureAwait(false);
        }
        catch (JellyfinException e)
        {
            return new LastSync(now, e.Code == 401 ? signInMessage : e.Message, false);
        }
        catch (Exception e) when (!ct.IsCancellationRequested)
        {
            return new LastSync(now, "Couldn't get the lists from the server: " + e.Message, false);
        }

        var wantedIds = plan.Wanted.Select(i => i.Id).ToHashSet();

        // 1. Remove anything that's been watched or dropped off the lists
        int removed = 0;
        foreach (var d in Store.Downloads)
        {
            if (wantedIds.Contains(d.Id)) continue;
            Store.DeleteFiles(d);
            Store.Remove(d.Id);
            removed++;
        }

        // 2. Add new items, refresh details of existing ones
        var dir = Store.DownloadFolder();
        var dirPrefix = Path.GetFullPath(dir).TrimEnd('\\') + "\\";
        foreach (var item in plan.Wanted)
        {
            var existing = Store.Get(item.Id);
            if (existing == null)
            {
                Store.Upsert(NewDownload(item, dir));
                continue;
            }
            bool keepLocalProgress = Store.HasPending(item.Id);
            bool replacedOnServer = existing.Status == DownloadStatus.Done && item.SizeBytes > 0 &&
                                    File.Exists(existing.FilePath) &&
                                    new FileInfo(existing.FilePath).Length != item.SizeBytes;
            if (replacedOnServer) Store.DeleteFiles(existing);
            // Nothing on disk yet (or its drive is gone) and it lives outside the current
            // folder: move it to the current folder, e.g. after choosing a new drive.
            bool moveHere = !existing.FilePath.StartsWith(dirPrefix, StringComparison.OrdinalIgnoreCase) &&
                            !File.Exists(existing.FilePath) && !File.Exists(existing.FilePath + ".part");
            string newPath = moveHere ? PathFor(item, dir) : existing.FilePath;
            bool adopted = moveHere && IsComplete(newPath, item.SizeBytes);
            bool restart = replacedOnServer || (moveHere && !adopted);
            Store.Update(item.Id, d => d with
            {
                FilePath = newPath,
                Name = item.Name,
                Overview = item.Overview,
                RunTimeTicks = item.RunTimeTicks > 0 ? item.RunTimeTicks : d.RunTimeTicks,
                SizeBytes = item.SizeBytes > 0 ? item.SizeBytes : d.SizeBytes,
                MediaSourceId = item.MediaSourceId ?? d.MediaSourceId,
                PositionTicks = keepLocalProgress ? d.PositionTicks : item.PositionTicks,
                Played = keepLocalProgress ? d.Played : item.Played,
                Status = adopted ? DownloadStatus.Done : restart ? DownloadStatus.Queued : d.Status,
                BytesDone = adopted ? item.SizeBytes : restart ? 0 : d.BytesDone,
            });
        }

        // Posters first (small), so queued items show artwork straight away
        foreach (var item in plan.Wanted)
        {
            if (ct.IsCancellationRequested) break;
            var d = Store.Get(item.Id);
            if (d != null) await FetchPoster(api, d, ct).ConfigureAwait(false);
        }

        // 3. Download what's missing, in priority order
        var queue = plan.Wanted
            .Select(i => Store.Get(i.Id))
            .Where(d => d != null && (d.Status != DownloadStatus.Done || !File.Exists(d.FilePath)))
            .Select(d => d!)
            .ToList();
        int added = 0, failed = 0;
        bool stopped = false;
        for (int i = 0; i < queue.Count; i++)
        {
            if (ct.IsCancellationRequested)
            {
                stopped = true;
                break;
            }
            var d = queue[i];
            string label = d.DisplayTitle;
            string header = $"Downloading {i + 1} of {queue.Count}";
            Report(new SyncState(true, header, label, 0));

            try
            {
                var folder = Path.GetDirectoryName(d.FilePath);
                if (!string.IsNullOrEmpty(folder)) Directory.CreateDirectory(folder);
            }
            catch (Exception e)
            {
                Store.Update(d.Id, x => x with { Status = DownloadStatus.Failed, Error = "Can't create the folder: " + e.Message });
                failed++;
                continue;
            }

            var part = d.FilePath + ".part";
            long partBytes = File.Exists(part) ? new FileInfo(part).Length : 0;
            long needed = Math.Max(0, d.SizeBytes - partBytes);
            long free = Native.FreeBytes(d.FilePath);
            if (d.SizeBytes > 0 && free >= 0 && free < needed + ReserveBytes)
            {
                Store.Update(d.Id, x => x with { Status = DownloadStatus.Failed, Error = "Not enough space on the drive" });
                failed++;
                continue;
            }

            Store.Update(d.Id, x => x with { Status = DownloadStatus.Downloading, Error = null });
            try
            {
                await DownloadFile(api, d, ct, (done, total) =>
                {
                    Store.Update(d.Id, x => x with { BytesDone = done, SizeBytes = total > 0 ? total : x.SizeBytes }, persist: false);
                    Report(new SyncState(true, header, label, total > 0 ? (double)done / total : -1));
                }).ConfigureAwait(false);
                await FetchPoster(api, d, ct).ConfigureAwait(false);
                Store.Update(d.Id, x => x with
                {
                    Status = DownloadStatus.Done,
                    BytesDone = new FileInfo(x.FilePath).Length,
                    Error = null,
                });
                added++;
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                Store.Update(d.Id, x => x with { Status = DownloadStatus.Queued });
                stopped = true;
                break;
            }
            catch (Exception e)
            {
                Log.Error(e, "download " + d.DisplayTitle);
                Store.Update(d.Id, x => x with { Status = DownloadStatus.Failed, Error = e.Message });
                failed++;
                // If the connection has gone, don't burn through the rest of the queue.
                if ((e is IOException || e is HttpRequestException) && !await Reachable(api).ConfigureAwait(false)) break;
            }
        }

        CleanPosters();

        var parts = new List<string>();
        if (added > 0) parts.Add($"{added} downloaded");
        if (removed > 0) parts.Add($"{removed} removed");
        if (failed > 0) parts.Add($"{failed} failed");
        if (plan.SkippedForSpace > 0) parts.Add($"{plan.SkippedForSpace} skipped (storage limit)");
        int remaining = Store.Downloads.Count(x => x.Status == DownloadStatus.Queued);
        if (remaining > 0) parts.Add($"{remaining} still to download");
        if (stopped) parts.Add("stopped early");
        string summary = parts.Count == 0
            ? "Everything's up to date"
            : char.ToUpper(parts[0][0]) + string.Join(" · ", parts)[1..];
        return new LastSync(now, summary, failed == 0, added > 0 || removed > 0);
    }

    private static Download NewDownload(RemoteItem item, string dir)
    {
        var path = PathFor(item, dir);
        bool complete = IsComplete(path, item.SizeBytes);
        return new Download
        {
            Id = item.Id,
            Type = item.Type,
            Name = item.Name,
            SeriesId = item.SeriesId,
            SeriesName = item.SeriesName,
            Season = item.Season,
            Episode = item.Episode,
            Year = item.Year,
            Overview = item.Overview,
            RunTimeTicks = item.RunTimeTicks,
            SizeBytes = item.SizeBytes,
            MediaSourceId = item.MediaSourceId,
            FilePath = path,
            PosterPath = Path.Combine(AppPaths.PostersDir, (item.SeriesId ?? item.Id) + ".jpg"),
            PositionTicks = item.PositionTicks,
            Played = item.Played,
            Status = complete ? DownloadStatus.Done : DownloadStatus.Queued,
            BytesDone = complete ? item.SizeBytes : 0,
        };
    }

    /// <summary>
    /// Readable location like Movies\Title (Year).mkv. Never reuses a name another download,
    /// or a file JellySync didn't create, already has.
    /// </summary>
    private static string PathFor(RemoteItem item, string dir)
    {
        var path = Path.GetFullPath(Path.Combine(dir, Naming.RelativePath(item)));
        bool takenByOther = Store.Downloads.Any(d => d.Id != item.Id && string.Equals(d.FilePath, path, StringComparison.OrdinalIgnoreCase));
        bool sameFileAlreadyThere = IsComplete(path, item.SizeBytes);
        if (takenByOther || (File.Exists(path) && !sameFileAlreadyThere))
        {
            var folder = Path.GetDirectoryName(path) ?? dir;
            var shortId = item.Id.Length > 8 ? item.Id[..8] : item.Id;
            path = Path.Combine(folder, $"{Path.GetFileNameWithoutExtension(path)} [{shortId}].{item.Extension}");
        }
        return path;
    }

    /// <summary>A file of exactly the expected size is already there (e.g. from an earlier sync to this drive).</summary>
    private static bool IsComplete(string path, long size) =>
        size > 0 && File.Exists(path) && new FileInfo(path).Length == size;

    private static async Task<bool> Reachable(JellyfinClient api)
    {
        try
        {
            await api.PublicServerName().ConfigureAwait(false);
            return true;
        }
        catch
        {
            return false;
        }
    }

    /// <summary>Downloads to a .part file (resuming if one exists), then renames it into place.</summary>
    private static async Task DownloadFile(JellyfinClient api, Download d, CancellationToken ct, Action<long, long> onBytes)
    {
        string part = d.FilePath + ".part";
        long existing = File.Exists(part) ? new FileInfo(part).Length : 0;

        using var request = api.NewRequest(HttpMethod.Get, api.StreamUrl(d.Id, d.MediaSourceId));
        if (existing > 0) request.Headers.Range = new RangeHeaderValue(existing, null);
        using var response = await JellyfinClient.Http
            .SendAsync(request, HttpCompletionOption.ResponseHeadersRead, ct)
            .ConfigureAwait(false);

        if ((int)response.StatusCode == 416)
        {
            // Range not satisfiable: the .part is already complete, or the file changed.
            if (d.SizeBytes > 0 && existing >= d.SizeBytes)
            {
                File.Move(part, d.FilePath, overwrite: true);
                return;
            }
            FileUtil.TryDelete(part);
            throw new IOException("The file changed on the server; it will restart next sync");
        }
        if (!response.IsSuccessStatusCode) throw new IOException($"Server returned {(int)response.StatusCode}");

        bool append = response.StatusCode == HttpStatusCode.PartialContent && existing > 0;
        if (!append) existing = 0;
        long? length = response.Content.Headers.ContentLength;
        long total = length is long len && len > 0 ? existing + len : d.SizeBytes;
        long done = existing;

        {
            await using var input = await response.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
            await using var output = new FileStream(part, append ? FileMode.Append : FileMode.Create, FileAccess.Write,
                FileShare.None, 1 << 20, useAsync: true);
            var buffer = new byte[1 << 20];
            long lastReported = done;
            while (true)
            {
                int n;
                using (var stall = CancellationTokenSource.CreateLinkedTokenSource(ct))
                {
                    // If the server goes quiet for 5 minutes, give up; the next sync resumes.
                    stall.CancelAfter(TimeSpan.FromMinutes(5));
                    try
                    {
                        n = await input.ReadAsync(buffer.AsMemory(0, buffer.Length), stall.Token).ConfigureAwait(false);
                    }
                    catch (OperationCanceledException) when (!ct.IsCancellationRequested)
                    {
                        throw new IOException("The server stopped sending data; it will resume next sync");
                    }
                }
                if (n == 0) break;
                await output.WriteAsync(buffer.AsMemory(0, n), ct).ConfigureAwait(false);
                done += n;
                if (done - lastReported >= 8L * 1024 * 1024)
                {
                    lastReported = done;
                    onBytes(done, total);
                }
            }
        }

        onBytes(done, total);
        if (total > 0 && done < total) throw new IOException("Download was cut off; it will resume next sync");
        File.Move(part, d.FilePath, overwrite: true);
    }

    private static async Task FetchPoster(JellyfinClient api, Download d, CancellationToken ct)
    {
        var path = d.PosterPath;
        if (path == null) return;
        if (File.Exists(path) && new FileInfo(path).Length > 0) return;
        try
        {
            using var request = api.NewRequest(HttpMethod.Get, api.ImageUrl(d.SeriesId ?? d.Id));
            using var response = await JellyfinClient.Http.SendAsync(request, ct).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode) return;
            var bytes = await response.Content.ReadAsByteArrayAsync(ct).ConfigureAwait(false);
            await File.WriteAllBytesAsync(path, bytes, ct).ConfigureAwait(false);
        }
        catch (Exception) when (!ct.IsCancellationRequested)
        {
            FileUtil.TryDelete(path);
        }
    }

    private static void CleanPosters()
    {
        try
        {
            var keep = Store.Downloads
                .Select(d => d.PosterPath)
                .Where(p => p != null)
                .Select(p => p!)
                .ToHashSet(StringComparer.OrdinalIgnoreCase);
            foreach (var f in Directory.EnumerateFiles(AppPaths.PostersDir))
            {
                if (!keep.Contains(f)) FileUtil.TryDelete(f);
            }
        }
        catch
        {
            // not important
        }
    }
}
