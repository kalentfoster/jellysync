using System.Text.RegularExpressions;

namespace JellySync.Core;

/// <summary>Readable, Windows-safe file names: Movies\Title (Year).mkv, TV\Show\Season 01\…</summary>
public static class Naming
{
    private static readonly Regex Illegal = new("[\\\\/:*?\"<>|\\p{Cc}]", RegexOptions.Compiled);
    private static readonly Regex Spaces = new("\\s+", RegexOptions.Compiled);

    private static readonly HashSet<string> Reserved = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    };

    public static string Clean(string s, int max = 120)
    {
        var t = Spaces.Replace(Illegal.Replace(s, " "), " ").Trim().TrimEnd('.', ' ');
        if (t.Length > max) t = t[..max].TrimEnd('.', ' ');
        if (t.Length == 0) t = "Untitled";
        if (Reserved.Contains(t)) t = "_" + t;
        return t;
    }

    private static string Two(int? n) => (n ?? 0).ToString("00");

    public static string RelativePath(RemoteItem item)
    {
        var ext = item.Extension;
        if (item.Type == "Episode")
        {
            var show = Clean(item.SeriesName ?? "Unknown show");
            var code = $"S{Two(item.Season)}E{Two(item.Episode)}";
            return Path.Combine("TV", show, $"Season {Two(item.Season)}", $"{Clean($"{show} - {code} - {item.Name}", 150)}.{ext}");
        }
        var title = item.Year is int y ? $"{item.Name} ({y})" : item.Name;
        return Path.Combine("Movies", $"{Clean(title, 150)}.{ext}");
    }
}
