using System.Windows;
using System.Windows.Controls;
using JellySync.Core;

namespace JellySync.UI;

public sealed class TvPage : UserControl
{
    private readonly StackPanel showList = new();
    private readonly TextBlock status = Ui.MutedText("Loading…", 14);
    private readonly JellyfinClient? api = JellyfinClient.FromSettings();
    private List<RemoteItem> nextUp = new();

    public TvPage()
    {
        var s = Settings.Current;
        var page = new StackPanel { Margin = new Thickness(32, 28, 32, 32) };
        page.Children.Add(Ui.Title("TV shows"));
        page.Children.Add(Ui.Margin(Ui.MutedText("Keeps the next unwatched episodes of each show ready on this PC.", 14), 0, 0, 0, 20));

        var daysRow = Ui.SettingRow("Ignore shows not watched for", "Stops old, abandoned shows from downloading.",
            Ui.Stepper(s.NextUpDays, 0, 365, v =>
            {
                Settings.Update(x => x.NextUpDays = v);
                _ = LoadShows();
            }, step: 15, format: v => v == 0 ? "No limit" : $"{v} days"));
        daysRow.Visibility = s.UseNextUp ? Visibility.Visible : Visibility.Collapsed;

        var settingsCard = Ui.Column(
            Ui.SettingRow("Episodes to keep per show", "You can change this for individual shows below.",
                Ui.Stepper(s.DefaultEpisodes, 1, 20, v =>
                {
                    Settings.Update(x => x.DefaultEpisodes = v);
                    RenderShows();
                })),
            Ui.SettingRow("Include shows I'm watching", "Uses Jellyfin's Next Up list, so a show is added as soon as you start it.",
                Ui.Toggle(s.UseNextUp, on =>
                {
                    Settings.Update(x => x.UseNextUp = on);
                    daysRow.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
                    _ = LoadShows();
                })),
            daysRow);
        page.Children.Add(Ui.Card(settingsCard));

        var header = new Grid { Margin = new Thickness(0, 16, 0, 12) };
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var title = Ui.Txt("Shows that will download", 20, weight: FontWeights.SemiBold);
        title.VerticalAlignment = VerticalAlignment.Center;
        header.Children.Add(title);
        var pin = Ui.Btn("+ Pin a show", PinShow, "PrimaryButton");
        Grid.SetColumn(pin, 1);
        header.Children.Add(pin);
        page.Children.Add(header);
        page.Children.Add(Ui.Margin(status, 0, 0, 0, 8));
        page.Children.Add(showList);

        Content = new ScrollViewer { Content = page, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        Loaded += (_, _) => _ = LoadShows();
    }

    private async Task LoadShows()
    {
        var s = Settings.Current;
        status.Text = "Loading…";
        status.Foreground = Theme.Muted;
        if (api != null && s.UserId != null && s.UseNextUp)
        {
            try
            {
                nextUp = await api.NextUp(s.UserId, s.NextUpDays);
            }
            catch (Exception e)
            {
                status.Text = "Couldn't reach Jellyfin: " + e.Message;
                status.Foreground = Theme.ErrorBrush;
                nextUp = new List<RemoteItem>();
                RenderShows(keepStatus: true);
                return;
            }
        }
        else
        {
            nextUp = new List<RemoteItem>();
        }
        RenderShows();
    }

    private void RenderShows(bool keepStatus = false)
    {
        var s = Settings.Current;
        var rows = new List<(string Id, string Name, RemoteItem? Next, ShowRule? Rule)>();
        var seen = new HashSet<string>();
        foreach (var ep in nextUp)
        {
            if (ep.SeriesId is not string sid || !seen.Add(sid)) continue;
            s.Shows.TryGetValue(sid, out var rule);
            rows.Add((sid, ep.SeriesName ?? "Unknown show", ep, rule));
        }
        foreach (var rule in s.Shows.Values.Where(r => r.Pinned && !seen.Contains(r.SeriesId)).OrderBy(r => r.Name))
        {
            rows.Add((rule.SeriesId, rule.Name, null, rule));
        }

        showList.Children.Clear();
        if (!keepStatus)
        {
            status.Text = rows.Count == 0
                ? "No shows yet. Start watching something in Jellyfin, or pin a show to download it from the first unwatched episode."
                : "";
        }
        foreach (var row in rows) showList.Children.Add(ShowRow(row.Id, row.Name, row.Next, row.Rule, s.DefaultEpisodes));
    }

    private UIElement ShowRow(string seriesId, string name, RemoteItem? next, ShowRule? rule, int defaultCount)
    {
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var poster = Ui.Poster(api != null ? Images.FromUrl(api.ImageUrl(seriesId, 200)) : null, 64, 96);
        poster.Margin = new Thickness(0, 0, 16, 0);
        grid.Children.Add(poster);

        bool pinned = rule?.Pinned ?? false;
        var info = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        info.Children.Add(Ui.Txt(name, 16, weight: FontWeights.SemiBold, wrap: TextWrapping.NoWrap));
        info.Children.Add(Ui.Txt(next != null ? $"Next up: {next.EpisodeLabel} · {next.Name}" : "Pinned: starts at the first unwatched episode",
            13, Theme.Muted, wrap: TextWrapping.NoWrap));
        var actions = Ui.Row(Ui.Btn(pinned ? "★ Pinned" : "☆ Pin", () =>
        {
            Settings.SetShowRule(new ShowRule { SeriesId = seriesId, Name = name, Pinned = !pinned, Count = rule?.Count });
            RenderShows();
        }, pinned ? "PrimaryButton" : "TonalButton"));
        actions.Margin = new Thickness(0, 8, 0, 0);
        if (rule?.Count != null)
        {
            actions.Children.Add(Ui.Btn($"Use default ({defaultCount})", () =>
            {
                Settings.SetShowRule(new ShowRule { SeriesId = seriesId, Name = name, Pinned = pinned, Count = null });
                RenderShows();
            }, "TextButton"));
        }
        info.Children.Add(actions);
        Grid.SetColumn(info, 1);
        grid.Children.Add(info);

        var stepper = Ui.Stepper(rule?.Count ?? defaultCount, 0, 20, v =>
        {
            Settings.SetShowRule(new ShowRule { SeriesId = seriesId, Name = name, Pinned = pinned, Count = v });
        }, format: v => v == 0 ? "Skip" : $"{v} eps");
        stepper.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(stepper, 2);
        grid.Children.Add(stepper);

        return Ui.Card(grid, 16);
    }

    private void PinShow()
    {
        var window = new PinShowWindow(api) { Owner = Window.GetWindow(this) };
        if (window.ShowDialog() == true && window.Selected is RemoteItem series)
        {
            var existing = Settings.Current.Shows.TryGetValue(series.Id, out var r) ? r : null;
            Settings.SetShowRule(new ShowRule { SeriesId = series.Id, Name = series.Name, Pinned = true, Count = existing?.Count });
            RenderShows();
        }
    }
}
