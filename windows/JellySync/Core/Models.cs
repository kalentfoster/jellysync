using System.Text.Json;
using System.Text.Json.Serialization;

namespace JellySync.Core;

public enum DownloadStatus { Queued, Downloading, Done, Failed }

/// <summary>Something that is (or is about to be) saved on this PC.</summary>
public sealed record Download
{
    public string Id { get; init; } = "";
    public string Type { get; init; } = "Movie";
    public string Name { get; init; } = "";
    public string? SeriesId { get; init; }
    public string? SeriesName { get; init; }
    public int? Season { get; init; }
    public int? Episode { get; init; }
    public int? Year { get; init; }
    public string Overview { get; init; } = "";
    public long RunTimeTicks { get; init; }
    public long SizeBytes { get; init; }
    public string? MediaSourceId { get; init; }
    public string FilePath { get; init; } = "";
    public string? PosterPath { get; init; }
    public DownloadStatus Status { get; init; } = DownloadStatus.Queued;
    public long BytesDone { get; init; }
    public long PositionTicks { get; init; }
    public bool Played { get; init; }
    public long AddedAt { get; init; } = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    public string? Error { get; init; }

    [JsonIgnore] public bool IsEpisode => Type == "Episode";

    [JsonIgnore]
    public string EpisodeLabel => Season is int s && Episode is int e ? $"S{s}E{e}" : "";

    [JsonIgnore]
    public double DownloadFraction => SizeBytes > 0 ? Math.Clamp((double)BytesDone / SizeBytes, 0, 1) : 0;

    [JsonIgnore]
    public double WatchedFraction => RunTimeTicks > 0 ? Math.Clamp((double)PositionTicks / RunTimeTicks, 0, 1) : 0;

    [JsonIgnore]
    public string DisplayTitle => IsEpisode
        ? string.Join(" · ", new[] { SeriesName, EpisodeLabel, Name }.Where(x => !string.IsNullOrEmpty(x)))
        : Name;
}

/// <summary>Watch progress made on this PC that still has to be sent to Jellyfin.</summary>
public sealed record PlaybackReport
{
    public string ItemId { get; init; } = "";
    public long PositionTicks { get; init; }
    public bool Played { get; init; }
    public long At { get; init; }
}

/// <summary>Live state of a running sync. Progress below 0 means unknown.</summary>
public sealed record SyncState(bool Running = false, string Message = "", string Detail = "", double Progress = -1);

public sealed record LastSync(long Time, string Summary, bool Ok, bool Changed = false);

/// <summary>A movie, episode or series as Jellyfin describes it.</summary>
public sealed record RemoteItem(
    string Id,
    string Name,
    string Type,
    string? SeriesId,
    string? SeriesName,
    int? Season,
    int? Episode,
    int? Year,
    string Overview,
    long RunTimeTicks,
    bool Played,
    long PositionTicks,
    bool IsVirtual,
    string? MediaSourceId,
    long SizeBytes,
    string Extension)
{
    public string EpisodeLabel => Season is int s && Episode is int e ? $"S{s}E{e}" : "";

    public static RemoteItem From(JsonElement o)
    {
        var userData = J.Obj(o, "UserData");
        JsonElement? source = null;
        if (o.TryGetProperty("MediaSources", out var sources) && sources.ValueKind == JsonValueKind.Array &&
            sources.GetArrayLength() > 0)
        {
            source = sources[0];
        }

        string? path = (source is JsonElement s1 ? J.Str(s1, "Path") : null) ?? J.Str(o, "Path");
        string? fromPath = null;
        if (path != null)
        {
            int dot = path.LastIndexOf('.');
            if (dot >= 0)
            {
                var ext = path[(dot + 1)..].ToLowerInvariant();
                if (ext.Length >= 2 && ext.Length <= 5 && ext.All(char.IsLetterOrDigit)) fromPath = ext;
            }
        }
        string? fromContainer = source is JsonElement s2 ? J.Str(s2, "Container")?.Split(',')[0].Trim() : null;
        if (string.IsNullOrEmpty(fromContainer)) fromContainer = null;

        var id = J.Str(o, "Id") ?? throw new FormatException("Jellyfin item without an Id");
        return new RemoteItem(
            Id: id,
            Name: J.Str(o, "Name") ?? "Untitled",
            Type: J.Str(o, "Type") ?? "",
            SeriesId: J.Str(o, "SeriesId"),
            SeriesName: J.Str(o, "SeriesName"),
            Season: J.Int(o, "ParentIndexNumber"),
            Episode: J.Int(o, "IndexNumber"),
            Year: J.Int(o, "ProductionYear"),
            Overview: J.Str(o, "Overview") ?? "",
            RunTimeTicks: J.Long(o, "RunTimeTicks"),
            Played: userData is JsonElement u1 && J.Bool(u1, "Played"),
            PositionTicks: userData is JsonElement u2 ? J.Long(u2, "PlaybackPositionTicks") : 0,
            IsVirtual: J.Str(o, "LocationType") == "Virtual",
            MediaSourceId: (source is JsonElement s3 ? J.Str(s3, "Id") : null) ?? id,
            SizeBytes: source is JsonElement s4 ? J.Long(s4, "Size") : 0,
            Extension: fromPath ?? fromContainer ?? "mkv");
    }
}

/// <summary>Null-safe readers for Jellyfin's JSON.</summary>
internal static class J
{
    private static bool TryGet(JsonElement e, string name, out JsonElement value)
    {
        value = default;
        return e.ValueKind == JsonValueKind.Object && e.TryGetProperty(name, out value);
    }

    public static string? Str(JsonElement e, string name) =>
        TryGet(e, name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() : null;

    public static int? Int(JsonElement e, string name)
    {
        if (TryGet(e, name, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var i)) return i;
        return null;
    }

    public static long Long(JsonElement e, string name)
    {
        if (TryGet(e, name, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var l)) return l;
        return 0;
    }

    public static bool Bool(JsonElement e, string name) =>
        TryGet(e, name, out var v) && v.ValueKind == JsonValueKind.True;

    public static JsonElement? Obj(JsonElement e, string name)
    {
        if (TryGet(e, name, out var v) && v.ValueKind == JsonValueKind.Object) return v;
        return null;
    }
}
