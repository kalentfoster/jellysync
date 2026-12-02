using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;
using JellySync.Core;

namespace JellySync.UI;

public sealed class MoviesPage : UserControl
{
    private readonly WrapPanel preview = new();
    private readonly TextBlock status = Ui.MutedText("Loading…", 14);
    private readonly DispatcherTimer debounce = new() { Interval = TimeSpan.FromMilliseconds(500) };
    private readonly JellyfinClient? api = JellyfinClient.FromSettings();
    private int count = Settings.Current.MovieCount;
    private int loadVersion;

    public MoviesPage()
    {
        var page = new StackPanel { Margin = new Thickness(32, 28, 32, 32) };
        page.Children.Add(Ui.Title("Movies"));
        page.Children.Add(Ui.Margin(Ui.MutedText("Keeps the newest movies added to your server that you haven't watched yet.", 14), 0, 0, 0, 20));

        var stepper = Ui.Stepper(count, 0, 100, v =>
        {
            count = v;
            Settings.Update(s => s.MovieCount = v);
            debounce.Stop();
            debounce.Start();
        }, bigStep: 5, format: v => v == 0 ? "Off" : v.ToString());
        page.Children.Add(Ui.Card(Ui.SettingRow(
            "Latest unwatched movies to keep",
            "When you finish one, it's removed at the next sync and the next newest movie downloads.",
            stepper)));

        page.Children.Add(Ui.Heading("Tonight's list"));
        page.Children.Add(Ui.Margin(status, 0, 0, 0, 12));
        page.Children.Add(preview);

        Content = new ScrollViewer { Content = page, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };

        debounce.Tick += (_, _) =>
        {
            debounce.Stop();
            _ = LoadPreview();
        };
        Loaded += (_, _) => _ = LoadPreview();
    }

    private async Task LoadPreview()
    {
        int version = ++loadVersion;
        preview.Children.Clear();
        var userId = Settings.Current.UserId;
        if (api == null || userId == null) return;
        if (count == 0)
        {
            status.Text = "Movie downloads are off.";
            return;
        }
        status.Text = "Loading…";
        try
        {
            var movies = await api.LatestMovies(userId, count);
            if (version != loadVersion) return;
            status.Text = movies.Count == 0 ? "No unwatched movies found." : $"{movies.Count} movies";
            var local = Store.Downloads.ToDictionary(d => d.Id);
            foreach (var m in movies)
            {
                local.TryGetValue(m.Id, out var d);
                preview.Children.Add(MovieTile(m, d));
            }
        }
        catch (Exception e)
        {
            if (version != loadVersion) return;
            status.Text = "Couldn't load the list from Jellyfin: " + e.Message;
            status.Foreground = Theme.ErrorBrush;
        }
    }

    private UIElement MovieTile(RemoteItem m, Download? local)
    {
        var col = new StackPanel { Width = 150, Margin = new Thickness(0, 0, 18, 18) };
        var grid = new Grid();
        grid.Children.Add(Ui.Poster(api != null ? Images.FromUrl(api.ImageUrl(m.Id, 300)) : null, 150, 225));
        var badgeText = local?.Status switch
        {
            DownloadStatus.Done => "On this PC",
            DownloadStatus.Downloading => "Downloading",
            DownloadStatus.Queued => "Queued",
            DownloadStatus.Failed => "Failed",
            _ => "Downloads tonight",
        };
        var badge = new Border
        {
            Background = new SolidColorBrush(Color.FromArgb(0xB0, 0, 0, 0)),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8, 3, 8, 3),
            Margin = new Thickness(8),
            HorizontalAlignment = HorizontalAlignment.Left,
            VerticalAlignment = VerticalAlignment.Bottom,
            Child = Ui.Txt(badgeText, 12, Brushes.White),
        };
        grid.Children.Add(badge);
        col.Children.Add(grid);
        col.Children.Add(Ui.Margin(Ui.Txt(m.Name, 14, weight: FontWeights.SemiBold), 0, 8, 0, 0));
        var meta = string.Join(" · ", new[] { m.Year?.ToString(), Fmt.Runtime(m.RunTimeTicks), m.SizeBytes > 0 ? Fmt.Bytes(m.SizeBytes) : null }
            .Where(x => !string.IsNullOrEmpty(x)));
        col.Children.Add(Ui.MutedText(meta, 12));
        return col;
    }
}
