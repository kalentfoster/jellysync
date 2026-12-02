namespace JellySync.Core;

/// <summary>Wanted: everything that should be on this PC, in download priority order.</summary>
public sealed record Plan(List<RemoteItem> Wanted, int SkippedForSpace, int ShowCount);

public static class SyncPlanner
{
    /// <summary>Throws if any server call fails, so a half-built plan never causes deletions.</summary>
    public static async Task<Plan> Build(JellyfinClient api, string userId, CancellationToken ct)
    {
        var s = Settings.Current;

        // Movies: newest unwatched
        var movies = s.MovieCount > 0 ? await api.LatestMovies(userId, s.MovieCount, ct) : new List<RemoteItem>();

        // TV: shows in Next Up, then pinned shows
        var rules = new Dictionary<string, ShowRule>(s.Shows);
        var nextUp = s.UseNextUp ? await api.NextUp(userId, s.NextUpDays, ct) : new List<RemoteItem>();
        var order = new List<string>();
        var nextEpisode = new Dictionary<string, string?>();
        foreach (var ep in nextUp)
        {
            if (ep.SeriesId is not string sid || nextEpisode.ContainsKey(sid)) continue;
            nextEpisode[sid] = ep.Id;
            order.Add(sid);
        }
        foreach (var rule in rules.Values)
        {
            if (rule.Pinned && !nextEpisode.ContainsKey(rule.SeriesId))
            {
                nextEpisode[rule.SeriesId] = null;
                order.Add(rule.SeriesId);
            }
        }

        var perShow = new List<List<RemoteItem>>();
        foreach (var seriesId in order)
        {
            int count = rules.TryGetValue(seriesId, out var r) && r.Count is int c ? c : s.DefaultEpisodes;
            if (count <= 0) continue;
            var eps = await api.Episodes(userId, seriesId, ct);
            if (eps.Count == 0) continue;
            int fromNextUp = nextEpisode[seriesId] is string id ? eps.FindIndex(e => e.Id == id) : -1;
            int start = fromNextUp >= 0 ? fromNextUp : eps.FindLastIndex(e => e.Played) + 1;
            perShow.Add(eps.Skip(start).Where(e => !e.Played).Take(count).ToList());
        }

        // Interleave so every show gets its next episode before any show gets a second one.
        var episodes = new List<RemoteItem>();
        for (int round = 0; ; round++)
        {
            bool any = false;
            foreach (var list in perShow)
            {
                if (round < list.Count)
                {
                    episodes.Add(list[round]);
                    any = true;
                }
            }
            if (!any) break;
        }

        var ordered = episodes.Concat(movies).ToList();
        long capBytes = s.CapGb * 1024L * 1024L * 1024L;
        if (capBytes <= 0) return new Plan(ordered, 0, perShow.Count);

        // Apply the storage cap in priority order. Once a show's episode doesn't fit,
        // skip that show's later episodes too, so there are no gaps.
        var wanted = new List<RemoteItem>();
        var blocked = new HashSet<string>();
        long total = 0;
        int skipped = 0;
        foreach (var item in ordered)
        {
            bool isBlocked = item.SeriesId != null && blocked.Contains(item.SeriesId);
            if (!isBlocked && total + item.SizeBytes <= capBytes)
            {
                wanted.Add(item);
                total += item.SizeBytes;
            }
            else
            {
                skipped++;
                if (item.SeriesId != null) blocked.Add(item.SeriesId);
            }
        }
        return new Plan(wanted, skipped, perShow.Count);
    }
}
