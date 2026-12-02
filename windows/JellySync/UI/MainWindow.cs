using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using JellySync.Core;

namespace JellySync.UI;

public sealed class MainWindow : Window
{
    private readonly ContentControl host = new();
    private readonly Dictionary<string, Button> nav = new();
    private readonly DispatcherTimer refreshTimer;
    private string current = "downloads";
    private bool refreshPending;

    public MainWindow()
    {
        Title = "JellySync";
        Width = 1240;
        Height = 820;
        MinWidth = 940;
        MinHeight = 600;
        Background = Theme.Bg;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        Theme.SetIcon(this);
        Native.UseDarkTitleBar(this);

        var root = new Grid();
        root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(220) });
        root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var sidebar = new StackPanel { Margin = new Thickness(12, 20, 12, 12) };
        sidebar.Children.Add(Ui.Margin(Ui.Txt("JellySync", 22, weight: FontWeights.SemiBold), 16, 0, 0, 24));
        AddNav(sidebar, "downloads", "On this PC");
        AddNav(sidebar, "movies", "Movies");
        AddNav(sidebar, "tv", "TV shows");
        AddNav(sidebar, "settings", "Settings");
        var sidebarBorder = new Border { Background = Theme.Surface, Child = sidebar };
        Grid.SetColumn(sidebarBorder, 0);
        root.Children.Add(sidebarBorder);

        Grid.SetColumn(host, 1);
        root.Children.Add(host);
        Content = root;

        // Redraw the downloads page at most a couple of times a second while things change.
        refreshTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(700) };
        refreshTimer.Tick += (_, _) =>
        {
            refreshTimer.Stop();
            if (!refreshPending) return;
            refreshPending = false;
            if (current == "downloads") Navigate("downloads");
        };
        Store.Changed += OnStoreChanged;
        Closed += (_, _) => Store.Changed -= OnStoreChanged;

        Navigate("downloads");
    }

    private void AddNav(Panel panel, string key, string label)
    {
        var button = Ui.Btn(label, () => Navigate(key), "NavButton");
        button.HorizontalAlignment = HorizontalAlignment.Stretch;
        button.Margin = new Thickness(0, 2, 0, 2);
        nav[key] = button;
        panel.Children.Add(button);
    }

    private void OnStoreChanged()
    {
        Dispatcher.InvokeAsync(() =>
        {
            refreshPending = true;
            if (!refreshTimer.IsEnabled) refreshTimer.Start();
        });
    }

    public void Navigate(string page)
    {
        double offset = 0;
        if (page == current && host.Content is DownloadsPage old) offset = old.Scroll.VerticalOffset;
        current = page;
        foreach (var (key, button) in nav)
        {
            button.Background = key == page ? Theme.SurfaceVariant : System.Windows.Media.Brushes.Transparent;
        }
        switch (page)
        {
            case "movies":
                host.Content = new MoviesPage();
                break;
            case "tv":
                host.Content = new TvPage();
                break;
            case "settings":
                host.Content = new SettingsPage();
                break;
            default:
                var downloads = new DownloadsPage();
                host.Content = downloads;
                if (offset > 0) downloads.Scroll.Loaded += (_, _) => downloads.Scroll.ScrollToVerticalOffset(offset);
                break;
        }
    }
}
