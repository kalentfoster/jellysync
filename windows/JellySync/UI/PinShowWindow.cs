using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using JellySync.Core;

namespace JellySync.UI;

/// <summary>Search your shows and pick one to pin.</summary>
public sealed class PinShowWindow : Window
{
    private readonly ListBox list = new()
    {
        Background = Theme.Surface,
        Foreground = Theme.TextBrush,
        BorderThickness = new Thickness(0),
        FontSize = 15,
        Height = 380,
    };
    private readonly TextBox search = new() { Margin = new Thickness(0, 0, 0, 12) };
    private readonly TextBlock status = Ui.MutedText("Loading your shows…", 13);
    private List<RemoteItem> all = new();

    public RemoteItem? Selected { get; private set; }

    public PinShowWindow(JellyfinClient? api)
    {
        Title = "Pin a show";
        Width = 520;
        SizeToContent = SizeToContent.Height;
        ResizeMode = ResizeMode.NoResize;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        Background = Theme.Bg;
        Theme.SetIcon(this);
        Native.UseDarkTitleBar(this);

        var pinButton = Ui.Btn("Pin", Pick, "PrimaryButton");
        var cancel = Ui.Margin(Ui.Btn("Cancel", () => DialogResult = false), 8, 0, 0, 0);
        var buttons = Ui.Row(pinButton, cancel);
        buttons.HorizontalAlignment = HorizontalAlignment.Right;
        buttons.Margin = new Thickness(0, 16, 0, 0);

        Content = new StackPanel
        {
            Margin = new Thickness(24),
            Children =
            {
                Ui.Margin(Ui.Txt("Search your shows", 15), 0, 0, 0, 6),
                search,
                status,
                list,
                buttons,
            },
        };

        search.TextChanged += (_, _) => Filter();
        list.MouseDoubleClick += (_, _) => Pick();
        list.KeyDown += (_, e) =>
        {
            if (e.Key == Key.Enter) Pick();
        };
        Loaded += async (_, _) =>
        {
            search.Focus();
            var userId = Settings.Current.UserId;
            if (api == null || userId == null) return;
            try
            {
                all = await api.AllSeries(userId);
                status.Text = $"{all.Count} shows";
                Filter();
            }
            catch (Exception e)
            {
                status.Text = "Couldn't load your shows: " + e.Message;
                status.Foreground = Theme.ErrorBrush;
            }
        };
    }

    private void Filter()
    {
        var q = search.Text.Trim();
        list.Items.Clear();
        foreach (var s in all.Where(s => q.Length == 0 || s.Name.Contains(q, StringComparison.OrdinalIgnoreCase)))
        {
            list.Items.Add(new ListBoxItem { Content = s.Name, Tag = s, Padding = new Thickness(8, 6, 8, 6) });
        }
    }

    private void Pick()
    {
        if (list.SelectedItem is ListBoxItem { Tag: RemoteItem series })
        {
            Selected = series;
            DialogResult = true;
        }
    }
}
