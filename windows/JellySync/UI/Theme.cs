using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using JellySync.Core;

namespace JellySync.UI;

public static class Theme
{
    public static readonly SolidColorBrush Bg = Brush(0x10, 0x10, 0x14);
    public static readonly SolidColorBrush Surface = Brush(0x17, 0x17, 0x1D);
    public static readonly SolidColorBrush SurfaceVariant = Brush(0x26, 0x26, 0x2F);
    public static readonly SolidColorBrush Primary = Brush(0xAA, 0x5C, 0xC3);
    public static readonly SolidColorBrush Secondary = Brush(0x00, 0xA4, 0xDC);
    public static readonly SolidColorBrush TextBrush = Brush(0xF2, 0xF2, 0xF5);
    public static readonly SolidColorBrush Muted = Brush(0xA8, 0xA8, 0xB3);
    public static readonly SolidColorBrush ErrorBrush = Brush(0xFF, 0x6B, 0x6B);

    private static SolidColorBrush Brush(byte r, byte g, byte b)
    {
        var brush = new SolidColorBrush(Color.FromRgb(r, g, b));
        brush.Freeze();
        return brush;
    }

    /// <summary>
    /// Button, switch and text box styles. Parsed at runtime inside try/catch: if anything here
    /// were wrong the app falls back to standard Windows controls instead of crashing.
    /// </summary>
    public static void Apply(Application app)
    {
        try
        {
            var dict = (ResourceDictionary)XamlReader.Parse(StylesXaml);
            app.Resources.MergedDictionaries.Add(dict);
        }
        catch (Exception e)
        {
            Log.Error(e, "loading styles");
        }
    }

    public static Style? StyleOf(string key) => Application.Current?.TryFindResource(key) as Style;

    public static void SetIcon(Window window)
    {
        try
        {
            window.Icon = BitmapFrame.Create(new Uri("pack://application:,,,/jellysync.ico", UriKind.Absolute));
        }
        catch
        {
            // default icon
        }
    }

    private const string StylesXaml = @"
<ResourceDictionary xmlns=""http://schemas.microsoft.com/winfx/2006/xaml/presentation""
                    xmlns:x=""http://schemas.microsoft.com/winfx/2006/xaml"">
  <Style x:Key=""BaseButton"" TargetType=""Button"">
    <Setter Property=""Foreground"" Value=""#F2F2F5""/>
    <Setter Property=""Background"" Value=""#2F2F3A""/>
    <Setter Property=""BorderBrush"" Value=""Transparent""/>
    <Setter Property=""BorderThickness"" Value=""0""/>
    <Setter Property=""Padding"" Value=""16,8""/>
    <Setter Property=""FontSize"" Value=""14""/>
    <Setter Property=""Cursor"" Value=""Hand""/>
    <Setter Property=""FocusVisualStyle"" Value=""{x:Null}""/>
    <Setter Property=""Template"">
      <Setter.Value>
        <ControlTemplate TargetType=""Button"">
          <Border x:Name=""Bd"" Background=""{TemplateBinding Background}"" BorderBrush=""{TemplateBinding BorderBrush}""
                  BorderThickness=""{TemplateBinding BorderThickness}"" CornerRadius=""8"" Padding=""{TemplateBinding Padding}"">
            <ContentPresenter HorizontalAlignment=""{TemplateBinding HorizontalContentAlignment}"" VerticalAlignment=""Center""/>
          </Border>
          <ControlTemplate.Triggers>
            <Trigger Property=""IsMouseOver"" Value=""True""><Setter TargetName=""Bd"" Property=""Opacity"" Value=""0.85""/></Trigger>
            <Trigger Property=""IsPressed"" Value=""True""><Setter TargetName=""Bd"" Property=""Opacity"" Value=""0.7""/></Trigger>
            <Trigger Property=""IsEnabled"" Value=""False""><Setter TargetName=""Bd"" Property=""Opacity"" Value=""0.35""/></Trigger>
          </ControlTemplate.Triggers>
        </ControlTemplate>
      </Setter.Value>
    </Setter>
  </Style>
  <Style TargetType=""Button"" BasedOn=""{StaticResource BaseButton}""/>
  <Style x:Key=""TonalButton"" TargetType=""Button"" BasedOn=""{StaticResource BaseButton}""/>
  <Style x:Key=""PrimaryButton"" TargetType=""Button"" BasedOn=""{StaticResource BaseButton}"">
    <Setter Property=""Background"" Value=""#AA5CC3""/>
    <Setter Property=""Foreground"" Value=""White""/>
  </Style>
  <Style x:Key=""TextButton"" TargetType=""Button"" BasedOn=""{StaticResource BaseButton}"">
    <Setter Property=""Background"" Value=""Transparent""/>
    <Setter Property=""Foreground"" Value=""#00A4DC""/>
    <Setter Property=""Padding"" Value=""8,6""/>
  </Style>
  <Style x:Key=""NavButton"" TargetType=""Button"" BasedOn=""{StaticResource BaseButton}"">
    <Setter Property=""Background"" Value=""Transparent""/>
    <Setter Property=""HorizontalContentAlignment"" Value=""Left""/>
    <Setter Property=""FontSize"" Value=""15""/>
    <Setter Property=""Padding"" Value=""16,10""/>
  </Style>
  <Style x:Key=""PlayerButton"" TargetType=""Button"" BasedOn=""{StaticResource BaseButton}"">
    <Setter Property=""Background"" Value=""Transparent""/>
    <Setter Property=""Foreground"" Value=""White""/>
    <Setter Property=""Padding"" Value=""10,6""/>
    <Setter Property=""FontSize"" Value=""16""/>
  </Style>
  <Style x:Key=""Switch"" TargetType=""CheckBox"">
    <Setter Property=""Cursor"" Value=""Hand""/>
    <Setter Property=""FocusVisualStyle"" Value=""{x:Null}""/>
    <Setter Property=""Template"">
      <Setter.Value>
        <ControlTemplate TargetType=""CheckBox"">
          <Border x:Name=""Track"" Width=""44"" Height=""24"" CornerRadius=""12"" Background=""#3A3A46"">
            <Ellipse x:Name=""Thumb"" Width=""18"" Height=""18"" Fill=""White"" HorizontalAlignment=""Left"" Margin=""3,0,0,0""/>
          </Border>
          <ControlTemplate.Triggers>
            <Trigger Property=""IsChecked"" Value=""True"">
              <Setter TargetName=""Track"" Property=""Background"" Value=""#AA5CC3""/>
              <Setter TargetName=""Thumb"" Property=""HorizontalAlignment"" Value=""Right""/>
              <Setter TargetName=""Thumb"" Property=""Margin"" Value=""0,0,3,0""/>
            </Trigger>
          </ControlTemplate.Triggers>
        </ControlTemplate>
      </Setter.Value>
    </Setter>
  </Style>
  <Style TargetType=""TextBox"">
    <Setter Property=""Background"" Value=""#1C1C23""/>
    <Setter Property=""Foreground"" Value=""#F2F2F5""/>
    <Setter Property=""CaretBrush"" Value=""#F2F2F5""/>
    <Setter Property=""BorderBrush"" Value=""#3A3A46""/>
    <Setter Property=""Padding"" Value=""8,6""/>
    <Setter Property=""FontSize"" Value=""15""/>
  </Style>
  <Style TargetType=""PasswordBox"">
    <Setter Property=""Background"" Value=""#1C1C23""/>
    <Setter Property=""Foreground"" Value=""#F2F2F5""/>
    <Setter Property=""CaretBrush"" Value=""#F2F2F5""/>
    <Setter Property=""BorderBrush"" Value=""#3A3A46""/>
    <Setter Property=""Padding"" Value=""8,6""/>
    <Setter Property=""FontSize"" Value=""15""/>
  </Style>
  <Style TargetType=""ProgressBar"">
    <Setter Property=""Height"" Value=""6""/>
    <Setter Property=""Foreground"" Value=""#AA5CC3""/>
    <Setter Property=""Background"" Value=""#2F2F3A""/>
    <Setter Property=""BorderThickness"" Value=""0""/>
  </Style>
</ResourceDictionary>";
}

/// <summary>Small factory helpers so the screens read clearly.</summary>
public static class Ui
{
    public static TextBlock Txt(string text, double size = 14, Brush? color = null, FontWeight? weight = null,
        TextWrapping wrap = TextWrapping.Wrap) => new()
    {
        Text = text,
        FontSize = size,
        Foreground = color ?? Theme.TextBrush,
        FontWeight = weight ?? FontWeights.Normal,
        TextWrapping = wrap,
        TextTrimming = wrap == TextWrapping.NoWrap ? TextTrimming.CharacterEllipsis : TextTrimming.None,
    };

    public static TextBlock Title(string text) => Margin(Txt(text, 28, weight: FontWeights.SemiBold), 0, 0, 0, 4);

    public static TextBlock Heading(string text) => Margin(Txt(text, 20, weight: FontWeights.SemiBold), 0, 16, 0, 12);

    public static TextBlock MutedText(string text, double size = 13) => Txt(text, size, Theme.Muted);

    public static T Margin<T>(T element, double left, double top, double right, double bottom) where T : FrameworkElement
    {
        element.Margin = new Thickness(left, top, right, bottom);
        return element;
    }

    public static Button Btn(string text, Action onClick, string style = "TonalButton")
    {
        var button = new Button { Content = text, Style = Theme.StyleOf(style) };
        button.Click += (_, _) => onClick();
        return button;
    }

    public static Border Card(UIElement child, double padding = 20) => new()
    {
        Background = Theme.Surface,
        CornerRadius = new CornerRadius(12),
        Padding = new Thickness(padding),
        Margin = new Thickness(0, 0, 0, 16),
        Child = child,
    };

    public static StackPanel Column(params UIElement[] children)
    {
        var panel = new StackPanel();
        foreach (var c in children) panel.Children.Add(c);
        return panel;
    }

    public static StackPanel Row(params UIElement[] children)
    {
        var panel = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
        foreach (var c in children) panel.Children.Add(c);
        return panel;
    }

    /// <summary>Label (and hint) on the left, control on the right.</summary>
    public static Grid SettingRow(string label, string? hint, UIElement control)
    {
        var grid = new Grid { Margin = new Thickness(0, 8, 0, 8) };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var text = Column(Txt(label, 15));
        if (!string.IsNullOrEmpty(hint)) text.Children.Add(MutedText(hint));
        text.Margin = new Thickness(0, 0, 16, 0);
        text.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(text, 0);
        grid.Children.Add(text);
        if (control is FrameworkElement fe) fe.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(control, 1);
        grid.Children.Add(control);
        return grid;
    }

    public static CheckBox Toggle(bool isChecked, Action<bool> onChange)
    {
        var box = new CheckBox { IsChecked = isChecked, Style = Theme.StyleOf("Switch") };
        box.Checked += (_, _) => onChange(true);
        box.Unchecked += (_, _) => onChange(false);
        return box;
    }

    /// <summary>− value + control (with optional −N / +N buttons).</summary>
    public static StackPanel Stepper(int value, int min, int max, Action<int> onChange, int step = 1, int bigStep = 0,
        Func<int, string>? format = null)
    {
        format ??= v => v.ToString();
        int current = value;
        var label = new TextBlock
        {
            Text = format(current),
            FontSize = 18,
            Foreground = Theme.TextBrush,
            MinWidth = 96,
            TextAlignment = TextAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(6, 0, 6, 0),
        };
        var buttons = new List<(Button Button, int Delta)>();

        void Set(int v)
        {
            current = Math.Clamp(v, min, max);
            label.Text = format(current);
            foreach (var (b, delta) in buttons) b.IsEnabled = delta < 0 ? current > min : current < max;
            onChange(current);
        }

        Button Make(string text, int delta)
        {
            var b = new Button { Content = text, Style = Theme.StyleOf("TonalButton"), MinWidth = 40, Margin = new Thickness(2, 0, 2, 0) };
            b.Click += (_, _) => Set(current + delta);
            buttons.Add((b, delta));
            return b;
        }

        var row = new StackPanel { Orientation = Orientation.Horizontal };
        if (bigStep > 0) row.Children.Add(Make($"−{bigStep}", -bigStep));
        row.Children.Add(Make("−", -step));
        row.Children.Add(label);
        row.Children.Add(Make("+", step));
        if (bigStep > 0) row.Children.Add(Make($"+{bigStep}", bigStep));
        foreach (var (b, delta) in buttons) b.IsEnabled = delta < 0 ? current > min : current < max;
        return row;
    }

    /// <summary>Rounded poster (image or placeholder) as a Border background.</summary>
    public static Border Poster(ImageSource? image, double width, double height) => new()
    {
        Width = width,
        Height = height,
        CornerRadius = new CornerRadius(10),
        Background = image != null
            ? new ImageBrush(image) { Stretch = Stretch.UniformToFill }
            : Theme.SurfaceVariant,
    };

    public static ProgressBar Progress(double fraction, Brush? color = null) => new()
    {
        Minimum = 0,
        Maximum = 1,
        Value = fraction,
        Height = 4,
        Margin = new Thickness(0, 4, 0, 0),
        Foreground = color ?? Theme.Primary,
        Background = Theme.SurfaceVariant,
        BorderThickness = new Thickness(0),
    };
}

public static class Fmt
{
    public static string Bytes(long b) =>
        b >= 1L << 30 ? $"{b / 1073741824.0:0.0} GB" : $"{b / 1048576.0:0} MB";

    public static string? Runtime(long ticks)
    {
        if (ticks <= 0) return null;
        long minutes = ticks / 600_000_000L;
        return minutes >= 60 ? $"{minutes / 60}h {minutes % 60}m" : $"{minutes}m";
    }

    public static string When(long unixMs)
    {
        var t = DateTimeOffset.FromUnixTimeMilliseconds(unixMs).ToLocalTime();
        var ago = DateTimeOffset.Now - t;
        if (ago.TotalMinutes < 1) return "just now";
        if (ago.TotalHours < 1) return $"{(int)ago.TotalMinutes} min ago";
        if (t.Date == DateTime.Today) return "today at " + t.ToString("h:mm tt");
        if (t.Date == DateTime.Today.AddDays(-1)) return "yesterday at " + t.ToString("h:mm tt");
        return t.ToString("d MMM 'at' h:mm tt");
    }

    public static string Hour(int h) => $"{(h % 12 == 0 ? 12 : h % 12)}:00 {(h < 12 ? "am" : "pm")}";

    public static string Clock(long ms)
    {
        var t = TimeSpan.FromMilliseconds(Math.Max(0, ms));
        return t.TotalHours >= 1 ? t.ToString(@"h\:mm\:ss") : t.ToString(@"m\:ss");
    }

    public static string Nightly()
    {
        var s = Settings.Current;
        var extra = new List<string>();
        if (s.WakeToSync) extra.Add("wakes the PC");
        if (s.OnlyOnAcPower) extra.Add("when plugged in");
        return $"Nightly around {Hour(s.SyncHour)}" + (extra.Count > 0 ? $" ({string.Join(", ", extra)})" : "");
    }
}

/// <summary>Poster images, cached so redraws during downloads are cheap.</summary>
public static class Images
{
    private static readonly Dictionary<string, ImageSource> Cache = new();

    public static ImageSource? FromFile(string? path)
    {
        try
        {
            if (path == null || !File.Exists(path)) return null;
            var key = path + "|" + File.GetLastWriteTimeUtc(path).Ticks;
            if (Cache.TryGetValue(key, out var cached)) return cached;
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.DecodePixelWidth = 300;
            bmp.UriSource = new Uri(path, UriKind.Absolute);
            bmp.EndInit();
            bmp.Freeze();
            Cache[key] = bmp;
            return bmp;
        }
        catch
        {
            return null;
        }
    }

    public static ImageSource? FromUrl(string url)
    {
        try
        {
            if (Cache.TryGetValue(url, out var cached)) return cached;
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.DecodePixelWidth = 300;
            bmp.UriSource = new Uri(url, UriKind.Absolute);
            bmp.EndInit();
            Cache[url] = bmp;
            return bmp;
        }
        catch
        {
            return null;
        }
    }
}
