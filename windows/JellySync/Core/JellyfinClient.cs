using System.Net.Http;
using System.Text;
using System.Text.Json;

namespace JellySync.Core;

public sealed class JellyfinException : Exception
{
    public int Code { get; }

    public JellyfinException(string message, int code = -1) : base(message)
    {
        Code = code;
    }
}

public sealed record AuthResult(string Token, string UserId, string UserName);

/// <summary>Jellyfin REST API. Works with the newer (10.9+) and older endpoint layouts.</summary>
public sealed class JellyfinClient
{
    public static readonly HttpClient Http = new(new SocketsHttpHandler
    {
        ConnectTimeout = TimeSpan.FromSeconds(10),
        PooledConnectionLifetime = TimeSpan.FromMinutes(5),
    })
    {
        Timeout = Timeout.InfiniteTimeSpan,
    };

    private const string Fields = "MediaSources,Path,Overview,DateCreated";

    private readonly string deviceId;

    public string BaseUrl { get; }
    public string? Token { get; set; }

    public JellyfinClient(string baseUrl, string deviceId, string? token = null)
    {
        BaseUrl = Normalize(baseUrl);
        this.deviceId = deviceId;
        Token = token;
    }

    public static JellyfinClient? FromSettings()
    {
        var s = Settings.Current;
        return s.IsSignedIn ? new JellyfinClient(s.ServerUrl, s.DeviceId, s.Token) : null;
    }

    public static string Normalize(string url)
    {
        var u = url.Trim().TrimEnd('/');
        if (!u.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
            !u.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            u = "http://" + u;
        }
        return u;
    }

    public string AuthHeader()
    {
        var device = Environment.MachineName.Replace("\"", "");
        var version = typeof(JellyfinClient).Assembly.GetName().Version?.ToString(3) ?? "0.1.0";
        var sb = new StringBuilder();
        sb.Append($"MediaBrowser Client=\"JellySync for Windows\", Device=\"{device}\", DeviceId=\"{deviceId}\", Version=\"{version}\"");
        if (!string.IsNullOrEmpty(Token)) sb.Append($", Token=\"{Token}\"");
        return sb.ToString();
    }

    public HttpRequestMessage NewRequest(HttpMethod method, string url)
    {
        var request = new HttpRequestMessage(method, url);
        var auth = AuthHeader();
        request.Headers.TryAddWithoutValidation("Authorization", auth);
        request.Headers.TryAddWithoutValidation("X-Emby-Authorization", auth);
        return request;
    }

    public string Url(string path, Dictionary<string, string?>? query = null)
    {
        var sb = new StringBuilder(BaseUrl).Append(path);
        char sep = '?';
        if (query != null)
        {
            foreach (var pair in query)
            {
                if (pair.Value == null) continue;
                sb.Append(sep).Append(Uri.EscapeDataString(pair.Key)).Append('=').Append(Uri.EscapeDataString(pair.Value));
                sep = '&';
            }
        }
        return sb.ToString();
    }

    private async Task<string> Exec(
        HttpMethod method,
        string path,
        Dictionary<string, string?>? query = null,
        string? body = null,
        CancellationToken ct = default)
    {
        using var request = NewRequest(method, Url(path, query));
        request.Headers.TryAddWithoutValidation("Accept", "application/json");
        if (body != null || method == HttpMethod.Post)
        {
            request.Content = new StringContent(body ?? "", Encoding.UTF8, "application/json");
        }
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(TimeSpan.FromSeconds(60));
        using var response = await Http.SendAsync(request, cts.Token).ConfigureAwait(false);
        var text = await response.Content.ReadAsStringAsync(cts.Token).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode)
        {
            throw new JellyfinException($"Jellyfin returned {(int)response.StatusCode} for {path}", (int)response.StatusCode);
        }
        return text;
    }

    private static List<RemoteItem> ParseItems(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var list = new List<RemoteItem>();
        if (doc.RootElement.ValueKind == JsonValueKind.Object &&
            doc.RootElement.TryGetProperty("Items", out var items) &&
            items.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in items.EnumerateArray()) list.Add(RemoteItem.From(item));
        }
        return list;
    }

    private static AuthResult ParseAuth(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        var token = J.Str(root, "AccessToken") ?? throw new JellyfinException("No access token in the reply");
        var user = J.Obj(root, "User") ?? throw new JellyfinException("No user in the reply");
        return new AuthResult(token, J.Str(user, "Id") ?? "", J.Str(user, "Name") ?? "");
    }

    // ---- server + sign-in ----

    public async Task<string> PublicServerName(CancellationToken ct = default)
    {
        var json = await Exec(HttpMethod.Get, "/System/Info/Public", ct: ct).ConfigureAwait(false);
        using var doc = JsonDocument.Parse(json);
        return J.Str(doc.RootElement, "ServerName") ?? "Jellyfin";
    }

    public async Task<AuthResult> AuthenticateByName(string user, string password)
    {
        var body = JsonSerializer.Serialize(new Dictionary<string, string> { ["Username"] = user, ["Pw"] = password });
        return ParseAuth(await Exec(HttpMethod.Post, "/Users/AuthenticateByName", body: body).ConfigureAwait(false));
    }

    public async Task<bool> QuickConnectEnabled()
    {
        try
        {
            var text = await Exec(HttpMethod.Get, "/QuickConnect/Enabled").ConfigureAwait(false);
            return text.Trim().Equals("true", StringComparison.OrdinalIgnoreCase);
        }
        catch
        {
            return false;
        }
    }

    /// <summary>Returns (secret, code). The code is what the user types into Jellyfin.</summary>
    public async Task<(string Secret, string Code)> QuickConnectInitiate()
    {
        string text;
        try
        {
            text = await Exec(HttpMethod.Post, "/QuickConnect/Initiate").ConfigureAwait(false);
        }
        catch (JellyfinException e) when (e.Code == 404 || e.Code == 405)
        {
            text = await Exec(HttpMethod.Get, "/QuickConnect/Initiate").ConfigureAwait(false);
        }
        using var doc = JsonDocument.Parse(text);
        return (J.Str(doc.RootElement, "Secret") ?? "", J.Str(doc.RootElement, "Code") ?? "");
    }

    public async Task<bool> QuickConnectAuthorized(string secret)
    {
        var text = await Exec(HttpMethod.Get, "/QuickConnect/Connect", new() { ["secret"] = secret }).ConfigureAwait(false);
        using var doc = JsonDocument.Parse(text);
        return J.Bool(doc.RootElement, "Authenticated");
    }

    public async Task<AuthResult> AuthenticateWithQuickConnect(string secret)
    {
        var body = JsonSerializer.Serialize(new Dictionary<string, string> { ["Secret"] = secret });
        return ParseAuth(await Exec(HttpMethod.Post, "/Users/AuthenticateWithQuickConnect", body: body).ConfigureAwait(false));
    }

    // ---- library ----

    private async Task<List<RemoteItem>> QueryItems(string userId, Dictionary<string, string?> query, CancellationToken ct)
    {
        try
        {
            var withUser = new Dictionary<string, string?>(query) { ["userId"] = userId };
            return ParseItems(await Exec(HttpMethod.Get, "/Items", withUser, ct: ct).ConfigureAwait(false));
        }
        catch (JellyfinException e) when (e.Code == 404)
        {
            return ParseItems(await Exec(HttpMethod.Get, $"/Users/{userId}/Items", query, ct: ct).ConfigureAwait(false));
        }
    }

    /// <summary>Newest unwatched movies, by date added to the server.</summary>
    public async Task<List<RemoteItem>> LatestMovies(string userId, int limit, CancellationToken ct = default)
    {
        var items = await QueryItems(userId, new()
        {
            ["IncludeItemTypes"] = "Movie",
            ["Recursive"] = "true",
            ["SortBy"] = "DateCreated",
            ["SortOrder"] = "Descending",
            ["Filters"] = "IsUnplayed",
            ["IsMissing"] = "false",
            ["Limit"] = limit.ToString(),
            ["Fields"] = Fields,
            ["EnableUserData"] = "true",
        }, ct).ConfigureAwait(false);
        return items.Where(i => !i.IsVirtual).ToList();
    }

    public Task<List<RemoteItem>> AllSeries(string userId, CancellationToken ct = default) =>
        QueryItems(userId, new()
        {
            ["IncludeItemTypes"] = "Series",
            ["Recursive"] = "true",
            ["SortBy"] = "SortName",
            ["SortOrder"] = "Ascending",
        }, ct);

    /// <summary>One "next" episode per show the user is part-way through.</summary>
    public async Task<List<RemoteItem>> NextUp(string userId, int cutoffDays, CancellationToken ct = default)
    {
        string? cutoff = cutoffDays > 0 ? DateTimeOffset.Now.AddDays(-cutoffDays).ToString("o") : null;
        var json = await Exec(HttpMethod.Get, "/Shows/NextUp", new()
        {
            ["userId"] = userId,
            ["Limit"] = "100",
            ["Fields"] = Fields,
            ["NextUpDateCutoff"] = cutoff,
            ["EnableResumable"] = "true",
            ["EnableRewatching"] = "false",
            ["EnableUserData"] = "true",
        }, ct: ct).ConfigureAwait(false);
        return ParseItems(json);
    }

    /// <summary>All real (non-missing) episodes of a show in watching order, specials excluded.</summary>
    public async Task<List<RemoteItem>> Episodes(string userId, string seriesId, CancellationToken ct = default)
    {
        var json = await Exec(HttpMethod.Get, $"/Shows/{seriesId}/Episodes", new()
        {
            ["userId"] = userId,
            ["Fields"] = Fields,
            ["EnableUserData"] = "true",
        }, ct: ct).ConfigureAwait(false);
        return ParseItems(json)
            .Where(e => !e.IsVirtual && e.Season != 0)
            .OrderBy(e => e.Season ?? int.MaxValue)
            .ThenBy(e => e.Episode ?? int.MaxValue)
            .ToList();
    }

    // ---- watch state ----

    public async Task MarkPlayed(string userId, string itemId, CancellationToken ct = default)
    {
        try
        {
            await Exec(HttpMethod.Post, $"/UserPlayedItems/{itemId}", new() { ["userId"] = userId }, ct: ct).ConfigureAwait(false);
        }
        catch (JellyfinException e) when (e.Code == 404 || e.Code == 405)
        {
            await Exec(HttpMethod.Post, $"/Users/{userId}/PlayedItems/{itemId}", ct: ct).ConfigureAwait(false);
        }
    }

    public async Task SavePosition(string userId, string itemId, long ticks, CancellationToken ct = default)
    {
        var body = JsonSerializer.Serialize(new Dictionary<string, long> { ["PlaybackPositionTicks"] = ticks });
        try
        {
            await Exec(HttpMethod.Post, $"/UserItems/{itemId}/UserData", new() { ["userId"] = userId }, body, ct).ConfigureAwait(false);
        }
        catch (JellyfinException e) when (e.Code == 404 || e.Code == 405)
        {
            // Older servers: report a stopped playback session at that position instead.
            var stopped = JsonSerializer.Serialize(new Dictionary<string, object>
            {
                ["ItemId"] = itemId,
                ["MediaSourceId"] = itemId,
                ["PositionTicks"] = ticks,
            });
            await Exec(HttpMethod.Post, "/Sessions/Playing/Stopped", body: stopped, ct: ct).ConfigureAwait(false);
        }
    }

    // ---- files ----

    /// <summary>The original file, byte for byte (resumable with a Range header).</summary>
    public string StreamUrl(string itemId, string? mediaSourceId) =>
        Url($"/Videos/{itemId}/stream", new() { ["static"] = "true", ["mediaSourceId"] = mediaSourceId ?? itemId });

    public string ImageUrl(string itemId, int maxWidth = 400) =>
        Url($"/Items/{itemId}/Images/Primary", new()
        {
            ["maxWidth"] = maxWidth.ToString(),
            ["quality"] = "90",
            ["api_key"] = Token,
        });
}
