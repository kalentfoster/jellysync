using System.Text;

namespace JellySync.Core;

public static class AppPaths
{
    public static string DataDir { get; } = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "JellySync");

    public static string PostersDir => Path.Combine(DataDir, "posters");
    public static string SettingsFile => Path.Combine(DataDir, "settings.json");
    public static string DownloadsFile => Path.Combine(DataDir, "downloads.json");
    public static string PendingFile => Path.Combine(DataDir, "pending.json");
    public static string LogFile => Path.Combine(DataDir, "log.txt");

    public static string DefaultDownloadFolder => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.MyVideos), "JellySync");

    public static void Ensure()
    {
        Directory.CreateDirectory(DataDir);
        Directory.CreateDirectory(PostersDir);
    }
}

public static class FileUtil
{
    /// <summary>Write to a temp file, then swap it in, so a crash never leaves half a file.</summary>
    public static void WriteAtomic(string path, string text)
    {
        var tmp = path + ".tmp";
        File.WriteAllText(tmp, text, new UTF8Encoding(false));
        File.Move(tmp, path, overwrite: true);
    }

    public static void TryDelete(string path)
    {
        try
        {
            if (File.Exists(path)) File.Delete(path);
        }
        catch
        {
            // in use or gone; ignore
        }
    }
}

/// <summary>Small log file in %LOCALAPPDATA%\JellySync for troubleshooting.</summary>
public static class Log
{
    private static readonly object Lock = new();

    public static void Info(string message)
    {
        try
        {
            lock (Lock)
            {
                var file = new FileInfo(AppPaths.LogFile);
                if (file.Exists && file.Length > 1_000_000) file.Delete();
                File.AppendAllText(AppPaths.LogFile, $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} {message}{Environment.NewLine}");
            }
        }
        catch
        {
            // logging must never break the app
        }
    }

    public static void Error(Exception e, string? context = null) =>
        Info($"ERROR {context}: {e}");
}
