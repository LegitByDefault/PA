using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using MyMedia.Windows.Models;
using MyMedia.Windows.Services;

namespace MyMedia.Windows;

public partial class MainWindow : Window
{
    private readonly SettingsService _settingsService = new();
    private readonly LibraryService _libraryService = new();
    private AppSettings _settings;
    private IReadOnlyList<MediaFile> _media = [];
    private string _filter = "All";
    private CancellationTokenSource? _scanCancellation;

    public MainWindow()
    {
        InitializeComponent();
        _settings = _settingsService.Load();
        Loaded += async (_, _) => await ScanAsync();
    }

    private async Task ScanAsync()
    {
        _scanCancellation?.Cancel();
        _scanCancellation?.Dispose();
        _scanCancellation = new CancellationTokenSource();
        StatusText.Text = "Scanning selected folders…";
        try
        {
            _media = await _libraryService.ScanAsync(_settings.LibraryFolders, _scanCancellation.Token);
            StatusText.Text = _settings.LibraryFolders.Count == 0
                ? "No folders selected. Use Add folder to choose media folders."
                : $"Indexed {_media.Count:N0} local media files in {_settings.LibraryFolders.Count} folder roots.";
            RenderGallery();
        }
        catch (OperationCanceledException) { }
        catch (Exception ex) { StatusText.Text = $"Scan failed: {ex.Message}"; }
    }

    private void RenderGallery()
    {
        GalleryPanel.Children.Clear();
        var search = SearchBox.Text.Trim();
        var filtered = _media.Where(item =>
        {
            var typeMatch = _filter switch
            {
                "Photos" => item.Kind == MediaKind.Photo,
                "Videos" => item.Kind == MediaKind.Video,
                "GIFs" => item.Kind == MediaKind.Gif,
                "Favorites" => _settings.Favorites.Contains(item.FullPath),
                _ => true
            };
            return typeMatch && (search.Length == 0 ||
                item.Name.Contains(search, StringComparison.OrdinalIgnoreCase) ||
                item.Folder.Contains(search, StringComparison.OrdinalIgnoreCase));
        }).ToList();

        CountText.Text = $"{filtered.Count:N0} ITEMS";
        foreach (var item in filtered)
        {
            var tile = new Border
            {
                Width = 178, Height = 202, Margin = new Thickness(5),
                Background = (Brush)FindResource("Panel"),
                CornerRadius = new CornerRadius(8),
                Cursor = System.Windows.Input.Cursors.Hand
            };
            var content = new DockPanel();
            var caption = new StackPanel { Margin = new Thickness(9, 6, 9, 8) };
            caption.Children.Add(new TextBlock { Text = item.Name, FontWeight = FontWeights.SemiBold,
                TextTrimming = TextTrimming.CharacterEllipsis, ToolTip = item.FullPath });
            caption.Children.Add(new TextBlock { Text = item.Kind.ToString().ToUpperInvariant() + " · " + FormatSize(item.Size),
                Foreground = Brushes.LightGray, FontSize = 10, Margin = new Thickness(0, 3, 0, 0) });
            DockPanel.SetDock(caption, Dock.Bottom);
            content.Children.Add(caption);

            var preview = new Border { Background = new SolidColorBrush(Color.FromRgb(30, 33, 39)), ClipToBounds = true };
            if (item.Kind == MediaKind.Video)
            {
                preview.Child = new TextBlock { Text = "VIDEO", FontSize = 15, FontWeight = FontWeights.Bold,
                    Foreground = (Brush)FindResource("Accent"), HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center };
            }
            else
            {
                try
                {
                    var bitmap = new BitmapImage();
                    bitmap.BeginInit();
                    bitmap.UriSource = new Uri(item.FullPath);
                    bitmap.CacheOption = BitmapCacheOption.OnLoad;
                    bitmap.DecodePixelWidth = 360;
                    bitmap.EndInit();
                    preview.Child = new Image { Source = bitmap, Stretch = Stretch.UniformToFill };
                }
                catch
                {
                    preview.Child = new TextBlock { Text = item.Extension.ToUpperInvariant(),
                        Foreground = Brushes.LightGray, HorizontalAlignment = HorizontalAlignment.Center,
                        VerticalAlignment = VerticalAlignment.Center };
                }
            }
            content.Children.Add(preview);
            tile.Child = content;
            tile.MouseLeftButtonUp += (_, _) => OpenItem(item);
            tile.ContextMenu = BuildContextMenu(item);
            GalleryPanel.Children.Add(tile);
        }
    }

    private ContextMenu BuildContextMenu(MediaFile item)
    {
        var menu = new ContextMenu();
        var open = new MenuItem { Header = "Open" };
        open.Click += (_, _) => OpenItem(item);
        var show = new MenuItem { Header = "Show in File Explorer" };
        show.Click += (_, _) => Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{item.FullPath}\"") { UseShellExecute = true });
        var favorite = new MenuItem { Header = _settings.Favorites.Contains(item.FullPath) ? "Remove favorite" : "Add favorite" };
        favorite.Click += (_, _) =>
        {
            if (!_settings.Favorites.Add(item.FullPath)) _settings.Favorites.Remove(item.FullPath);
            _settingsService.Save(_settings);
            RenderGallery();
        };
        var copy = new MenuItem { Header = "Copy file path" };
        copy.Click += (_, _) => Clipboard.SetText(item.FullPath);
        menu.Items.Add(open); menu.Items.Add(show); menu.Items.Add(favorite); menu.Items.Add(copy);
        return menu;
    }

    private static void OpenItem(MediaFile item)
    {
        try { Process.Start(new ProcessStartInfo(item.FullPath) { UseShellExecute = true }); }
        catch (Exception ex) { MessageBox.Show(ex.Message, "Unable to open file", MessageBoxButton.OK, MessageBoxImage.Error); }
    }

    private async void AddFolder_Click(object sender, RoutedEventArgs e)
    {
        using var picker = new System.Windows.Forms.FolderBrowserDialog { Description = "Choose a folder containing media", UseDescriptionForTitle = true };
        if (picker.ShowDialog() != System.Windows.Forms.DialogResult.OK) return;
        if (!_settings.LibraryFolders.Contains(picker.SelectedPath, StringComparer.OrdinalIgnoreCase))
        {
            _settings.LibraryFolders.Add(picker.SelectedPath);
            _settingsService.Save(_settings);
        }
        await ScanAsync();
    }

    private async void Rescan_Click(object sender, RoutedEventArgs e) => await ScanAsync();
    private void SearchBox_TextChanged(object sender, TextChangedEventArgs e) => RenderGallery();
    private void Filter_Click(object sender, RoutedEventArgs e)
    {
        if (sender is Button button && button.Content is string value)
        {
            _filter = value;
            RenderGallery();
        }
    }

    private void Settings_Click(object sender, RoutedEventArgs e)
    {
        var settings = new SettingsWindow(_settings, _settingsService) { Owner = this };
        settings.ShowDialog();
        _settings = _settingsService.Load();
        _ = ScanAsync();
    }

    private static string FormatSize(long bytes) => bytes switch
    {
        >= 1_000_000_000 => $"{bytes / 1_000_000_000d:0.0} GB",
        >= 1_000_000 => $"{bytes / 1_000_000d:0.0} MB",
        >= 1_000 => $"{bytes / 1_000d:0} KB",
        _ => $"{bytes} B"
    };
}