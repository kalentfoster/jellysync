using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using JellySync.Core;

namespace JellySync.UI;

/// <summary>"On this PC": sync status and everything downloaded.</summary>
public sealed class DownloadsPage : UserControl
{
    public ScrollViewer Scroll { get; }

    public DownloadsPage()
    {
        var downloads = Store.Downloads;
        var sync = Store.Sync;
        var s = Settings.Current;

        var movies = downloads.Where(d => !d.IsEpisode).OrderByDescending(d => d.AddedAt).ToList();
        var shows = downloads.Where(d => d.IsEpisode)
            .GroupBy(d => d.SeriesId ?? d.SeriesName ?? "")
            .Select(g => g.OrderBy(e => e.Season ?? 0).ThenBy(e => e.Episode ?? 0).ToList())
            .OrderBy(l => l[0].SeriesName ?? "")
            .ToList();
        long used = downloads.Sum(d => d.Status == DownloadStatus.Done ? d.SizeBytes : d.BytesDone);
        long free = Native.FreeBytes(Store.DownloadFolder());
        int episodeCount = downloads.Count(d => d.IsEpisode);

        var page = new StackPanel { Margin = new Thickness(32, 28, 32, 32) };
        page.Children.Add(Ui.Title("On this PC"));
        page.Children.Add(Ui.Margin(Ui.MutedText(
            $"{movies.Count} movies · {episodeCount} episodes · {Fmt.Bytes(used)} used · " +
            (free >= 0 ? $"{Fmt.Bytes(free)} free" : "drive not connected") +
            $" · {Store.DownloadFolder()}", 14), 0, 0, 0, 20));

        page.Children.Add(SyncCard(sync, s));

        if (downloads.Count == 0)
        {
            page.Children.Add(Ui.Margin(Ui.MutedText(
                "Nothing downloaded yet. Set how many movies and episodes you want in Movies and TV shows, then click Sync now.", 15),
                0, 16, 0, 0));
        }

        if (shows.Count > 0)
        {
            page.Children.Add(Ui.Heading("TV shows"));
            foreach (var eps in shows) page.Children.Add(ShowBlock(eps));
        }

        if (movies.Count > 0)
        {
            page.Children.Add(Ui.Heading("Movies"));
            var wrap = new WrapPanel();
            foreach (var m in movies) wrap.Children.Add(MovieCard(m));
            page.Children.Add(wrap);
        }

        Scroll = new ScrollViewer { Content = page, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        Content = Scroll;
    }

    private static UIElement SyncCard(SyncState sync, AppSettings s)
    {
        var col = new StackPanel();
        if (sync.Running)
        {
            col.Children.Add(Ui.Txt(sync.Message, 16, weight: FontWeights.SemiBold));
            if (!string.IsNullOrEmpty(sync.Detail)) col.Children.Add(Ui.Txt(sync.Detail, 14, Theme.Muted, wrap: TextWrapping.NoWrap));
            var bar = new ProgressBar
            {
                Minimum = 0,
                Maximum = 1,
                Height = 6,
                Margin = new Thickness(0, 10, 0, 12),
                IsIndeterminate = sync.Progress < 0,
                Value = Math.Max(0, sync.Progress),
            };
            col.Children.Add(bar);
            col.Children.Add(Ui.Row(Ui.Btn("Stop", SyncEngine.RequestStop)));
            return Ui.Card(col);
        }

        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var text = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        text.Children.Add(Ui.Txt(s.LastSyncTime == 0 ? "Not synced yet" : $"Last sync {Fmt.When(s.LastSyncTime)}", 16, weight: FontWeights.SemiBold));
        if (!string.IsNullOrEmpty(s.LastSyncSummary))
        {
            text.Children.Add(Ui.Txt(s.LastSyncSummary, 14, s.LastSyncOk ? Theme.Muted : Theme.ErrorBrush));
        }
        text.Children.Add(Ui.MutedText(Fmt.Nightly(), 12));
        Grid.SetColumn(text, 0);
        grid.Children.Add(text);
        var button = Ui.Btn("Sync now", () => App.Instance.StartSync(), "PrimaryButton");
        button.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(button, 1);
        grid.Children.Add(button);
        return Ui.Card(grid);
    }

    private static void Play(Download d)
    {
        switch (d.Status)
        {
            case DownloadStatus.Done when File.Exists(d.FilePath):
                new PlayerWindow(d).Show();
                break;
            case DownloadStatus.Done:
                MessageBox.Show("That file isn't available. If it's on an external drive, plug the drive in.", "JellySync");
                break;
            case DownloadStatus.Downloading:
                MessageBox.Show("Still downloading.", "JellySync");
                break;
            case DownloadStatus.Queued:
                MessageBox.Show("Waiting to download at the next sync.", "JellySync");
                break;
            default:
                MessageBox.Show($"Download failed: {d.Error ?? "unknown error"}. It will retry at the next sync.", "JellySync");
                break;
        }
    }

    private static UIElement StatusLine(Download d)
    {
        switch (d.Status)
        {
            case DownloadStatus.Done:
                if (!File.Exists(d.FilePath)) return Ui.Txt("File not found. Is the drive plugged in?", 12, Theme.ErrorBrush);
                if (d.Played) return Ui.Txt("Watched · removed at next sync", 12, Theme.Secondary);
                if (d.PositionTicks > 0) return Ui.Progress(d.WatchedFraction);
                return new Border();
            case DownloadStatus.Downloading:
                return Ui.Column(
                    Ui.Txt($"Downloading {(int)(d.DownloadFraction * 100)}%", 12, Theme.Secondary),
                    Ui.Progress(d.DownloadFraction, Theme.Secondary));
            case DownloadStatus.Queued:
                return Ui.Txt($"Queued · {Fmt.Bytes(d.SizeBytes)}", 12, Theme.Muted);
            default:
                return Ui.Txt($"Failed: {d.Error ?? "unknown error"}", 12, Theme.ErrorBrush);
        }
    }

    private static UIElement MovieCard(Download d)
    {
        var col = new StackPanel { Width = 170, Margin = new Thickness(0, 0, 20, 20), Cursor = Cursors.Hand };
        var poster = Ui.Poster(Images.FromFile(d.PosterPath), 170, 255);
        if (d.Status != DownloadStatus.Done) poster.Opacity = 0.5;
        col.Children.Add(poster);
        col.Children.Add(Ui.Margin(Ui.Txt(d.Name, 14, weight: FontWeights.SemiBold), 0, 8, 0, 0));
        var meta = string.Join(" · ", new[] { d.Year?.ToString(), Fmt.Runtime(d.RunTimeTicks) }.Where(x => !string.IsNullOrEmpty(x)));
        if (meta.Length > 0) col.Children.Add(Ui.MutedText(meta, 12));
        col.Children.Add(StatusLine(d));
        col.MouseLeftButtonUp += (_, _) => Play(d);
        return col;
    }

    private static UIElement ShowBlock(List<Download> episodes)
    {
        var first = episodes[0];
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var poster = Ui.Poster(Images.FromFile(first.PosterPath), 110, 165);
        poster.VerticalAlignment = VerticalAlignment.Top;
        poster.Margin = new Thickness(0, 0, 20, 0);
        Grid.SetColumn(poster, 0);
        grid.Children.Add(poster);

        var list = new StackPanel();
        list.Children.Add(Ui.Margin(Ui.Txt(first.SeriesName ?? "Unknown show", 20, weight: FontWeights.SemiBold), 0, 0, 0, 8));
        foreach (var ep in episodes)
        {
            var row = new Grid { Margin = new Thickness(0, 2, 0, 2), Background = System.Windows.Media.Brushes.Transparent, Cursor = Cursors.Hand };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(80) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var label = Ui.Txt(ep.EpisodeLabel, 14, Theme.Secondary, FontWeights.SemiBold);
            label.Margin = new Thickness(0, 6, 0, 6);
            Grid.SetColumn(label, 0);
            row.Children.Add(label);
            var middle = Ui.Column(Ui.Txt(ep.Name, 15, wrap: TextWrapping.NoWrap), StatusLine(ep));
            middle.Margin = new Thickness(0, 6, 0, 6);
            Grid.SetColumn(middle, 1);
            row.Children.Add(middle);
            var runtime = Ui.MutedText(Fmt.Runtime(ep.RunTimeTicks) ?? "", 12);
            runtime.Margin = new Thickness(12, 6, 0, 6);
            Grid.SetColumn(runtime, 2);
            row.Children.Add(runtime);
            row.MouseEnter += (_, _) => row.Background = Theme.SurfaceVariant;
            row.MouseLeave += (_, _) => row.Background = System.Windows.Media.Brushes.Transparent;
            row.MouseLeftButtonUp += (_, _) => Play(ep);
            list.Children.Add(row);
        }
        Grid.SetColumn(list, 1);
        grid.Children.Add(list);
        return Ui.Card(grid, 16);
    }
}
